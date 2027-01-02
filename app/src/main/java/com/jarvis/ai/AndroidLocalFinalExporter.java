package com.jarvis.ai;

import android.content.Context;
import android.graphics.*;
import android.media.*;
import android.net.Uri;
import android.os.*;
import android.text.*;
import androidx.media3.common.*;
import androidx.media3.common.audio.ToInt16PcmAudioProcessor;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.effect.*;
import androidx.media3.transformer.*;
import java.io.*;
import java.nio.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicReference;
import com.jarvis.ai.LocalFinalVideoService.*;

/** Native Media3 editor: clip timeline, original narration, captions and quiet transition SFX. */
@UnstableApi
final class AndroidLocalFinalExporter implements LocalFinalVideoService.Exporter {
    private final Context ctx;
    private boolean sceneBackgroundMusicEnabled = true;
    private org.json.JSONObject lastSceneBackgroundMusic;
    @Override public boolean supportsSceneBackgroundMusic() { return true; }
    @Override public boolean supportsSceneIntroArtwork() { return true; }
    private boolean verifyIntroArtwork;
    @Override public void setSceneBackgroundMusicEnabled(boolean enabled) {
        sceneBackgroundMusicEnabled = enabled;
        lastSceneBackgroundMusic = null;
    }
    @Override public org.json.JSONObject sceneBackgroundMusicReport() { return lastSceneBackgroundMusic; }

    private void mixMasterWithSceneMusic(File voice, File sound, File masterAudio, AudioInfo info,
            MasterAudioVideoSync.MasterTimeline master, LocalFinalEditPlan plan,
            List<String> scripts, Cancellation cancel) throws Exception {
        int rate = Math.max(8000, info.rate);
        SceneBackgroundMusic.Mix music = AndroidSceneBackgroundMusic.prepare(
            ctx, masterAudio.getParentFile(), plan, scripts, scripts, rate,
            master.exactSampleCount(rate), cancel, sceneBackgroundMusicEnabled);
        MasterAudioVideoSync.mixNarrationAndSfxToMasterWav(voice, sound, masterAudio, info, master, cancel, music);
        lastSceneBackgroundMusic = AndroidSceneBackgroundMusic.report(music);
    }
    private int verifiedParts;
    @Override public int verifiedRenderParts(){return verifiedParts;}
    private Sample4AuthoritativeTimeline.LoadedTimeline loadedAuthTimeline=Sample4AuthoritativeTimeline.LoadedTimeline.empty();
    private org.json.JSONObject lastAuthoritativeTimelineJson;
    @Override public void setAuthoritativeTimeline(Sample4AuthoritativeTimeline.LoadedTimeline timeline){
        loadedAuthTimeline=timeline!=null?timeline:Sample4AuthoritativeTimeline.LoadedTimeline.empty();
    }
    @Override public org.json.JSONObject authoritativeTimelineJson(){return lastAuthoritativeTimelineJson;}
    @Override public Sample4EncodedVisualVerifier.VerificationReport reverifyExistingMp4(
        File mp4,File voice,AudioInfo info,LocalFinalEditPlan plan,List<String> scripts,
        File diagnosticsDir,Cancellation cancel,Progress progress
    )throws Exception{
        LocalFinalVideoService.check(cancel);
        verifyIntroArtwork=false; // Existing legacy MP4s are inspected without imposing a new render policy.
        File calDir=diagnosticsDir!=null?diagnosticsDir:(mp4!=null?mp4.getParentFile():ctx.getFilesDir());
        if(progress!=null)progress.report("STEP9_REVERIFYING_EXISTING_MP4_NO_RERENDER");
        AndroidDecoderCalibrator.CalibrationResult calRes=
            AndroidDecoderCalibrator.ensureCalibrated(ctx,calDir,cancel,progress);
        lastCalibrationStatus=calRes.status;
        lastCalibrationPassed=calRes.passed;
        lastCalibratedColorMeta=calRes.colorMetadata;
        lastVerificationNotes.clear();
        lastVerificationNotes.add("Re-verify existing MP4 (zero re-encode): "+calRes.status
            +(calRes.fromCache?" (CACHED)":"")+" "+calRes.diagnostic
            +" | timeline="+loadedAuthTimeline.source);
        if(!calRes.passed){
            throw new IOException(Sample4EncodedVisualVerifier.FAIL_CLASS_DECODER_CALIBRATION
                +": Existing MP4 preserved; calibration failed: "+calRes.diagnostic);
        }
        if(loadedAuthTimeline.isAuthoritative()){
            // V1026: Consume exact Step 8 persisted schedule OR fully migrated legacy trace schedule.
            lastResolvedPages=loadedAuthTimeline.resolvedPages;
            lastResolvedScrollStarts=loadedAuthTimeline.resolvedScrollStarts;
            lastPreflightReport=null;
        }else{
            Sample4PreflightScheduler.PreflightReport preflight=Sample4PreflightScheduler.validateAndResolve(
                plan,scripts,wordAlignments,orderedWordAlignments,timelines);
            lastPreflightReport=preflight;
            Map<Integer,Sample4MotionPlan.Page> mergedPages=new TreeMap<>(preflight.resolvedPages);
            Map<Integer,Long> mergedScrolls=new TreeMap<>(preflight.resolvedScrollStarts);
            // Keep any reliably recovered per-scene legacy traces instead of overwriting them with fallback guesses.
            if(loadedAuthTimeline.hasAnyRecoveredScenes()){
                mergedPages.putAll(loadedAuthTimeline.resolvedPages);
                mergedScrolls.putAll(loadedAuthTimeline.resolvedScrollStarts);
            }
            lastResolvedPages=mergedPages;
            lastResolvedScrollStarts=mergedScrolls;
            timelines=preflight.resolvedTimelines;
        }
        checkTracks(mp4,plan.duration);
        checkJoinedFrameClock(mp4,plan.duration,cancel);
        File ckStub=diagnosticsDir!=null?new File(diagnosticsDir,"existing"):null;
        List<LongVideoExportPlan.Part> parts=LongVideoExportPlan.segmented(plan.duration)
            ?LongVideoExportPlan.parts(plan):null;
        Sample4EncodedVisualVerifier.VerificationReport vr=checkNativeVisuals(
            mp4,plan,scripts,timelines,cancel,progress!=null?progress:s->{},parts,ckStub,null,Collections.emptyList());
        lastEncodedVerificationReport=vr;
        return vr;
    }
    @Override public Sample4EncodedVisualVerifier.VerificationReport repairAffectedParts(
        File existingMp4,List<File> artwork,List<String> scripts,File voice,AudioInfo info,
        LocalFinalEditPlan plan,List<Integer> affectedParts,File output,File checkpoints,
        File normalizedDir,Cancellation cancel,Progress progress
    )throws Exception{
        LocalFinalVideoService.check(cancel);
        verifyIntroArtwork=false;
        Set<Integer> affectedSet=new TreeSet<>(affectedParts!=null?affectedParts:Collections.emptyList());
        if(affectedSet.isEmpty())throw new IOException("No affected parts specified for selective repair");
        File normDir=normalizedDir!=null?normalizedDir
            :(checkpoints!=null&&checkpoints.getParentFile()!=null?new File(checkpoints.getParentFile(),"native_normalized")
            :new File(output.getParentFile(),"native_normalized"));
        Sample4AdaptiveArtwork.Prepared prepared=Sample4AdaptiveArtwork.prepare(
            artwork,scripts,plan,normDir,cancel,progress,wordAlignments,orderedWordAlignments);
        adaptiveScenes=prepared.accepted;
        ocrWarnings=prepared.ocrWarnings;timelines=prepared.timelines;normalizations=prepared.normalizations;embeddedResults=prepared.embeddedResults;
        Sample4PreflightScheduler.PreflightReport preflight=Sample4PreflightScheduler.validateAndResolve(
            plan,scripts,wordAlignments,orderedWordAlignments,timelines);
        lastPreflightReport=preflight;
        lastResolvedPages=preflight.resolvedPages;
        lastResolvedScrollStarts=preflight.resolvedScrollStarts;
        timelines=preflight.resolvedTimelines;
        if(!preflight.isReadyToEncode()){
            throw new IOException("PREFLIGHT_TIMELINE_ERROR: "+preflight.remainingUnresolvedErrors+" unresolved errors: "+preflight.unresolvedDetails);
        }
        loadedAuthTimeline=Sample4AuthoritativeTimeline.loadFromFinalMeta(
            new org.json.JSONObject().put("authoritativeTimeline",
                Sample4AuthoritativeTimeline.buildJson(plan,scripts,preflight,timelines,embeddedResults,
                    Sample4PagePlan.MODE,lastAlignmentFingerprint,
                    qualityReport!=null?qualityReport.primaryAlignmentMode:"")),
            sceneNumbersOf(plan));
        lastAuthoritativeTimelineJson=Sample4AuthoritativeTimeline.buildJson(
            plan,scripts,preflight,timelines,embeddedResults,
            Sample4PagePlan.MODE,lastAlignmentFingerprint,
            qualityReport!=null?qualityReport.primaryAlignmentMode:"");
        List<File> effectiveArtwork=prepared.effectiveImages.size()==artwork.size()?prepared.effectiveImages:artwork;
        List<SoundEffectSynthesizer.SfxCue> cues=LocalFinalVideoService.nativePageSfxCues(plan,scripts,adaptiveScenes,timelines);
        File workDir=checkpoints!=null?checkpoints:(new File(output.getParentFile(),"selective_repair_parts"));
        if(!workDir.isDirectory()&&!workDir.mkdirs())throw new IOException("Repair checkpoint directory unavailable");
        AndroidDecoderCalibrator.CalibrationResult calRes=
            AndroidDecoderCalibrator.ensureCalibrated(ctx,workDir,cancel,progress);
        lastCalibrationStatus=calRes.status;
        lastCalibrationPassed=calRes.passed;
        lastCalibratedColorMeta=calRes.colorMetadata;
        lastVerificationNotes.clear();
        lastVerificationNotes.add("Selective repair parts="+affectedSet+" | cal="+calRes.status);
        if(!calRes.passed){
            throw new IOException(Sample4EncodedVisualVerifier.FAIL_CLASS_DECODER_CALIBRATION+": "+calRes.diagnostic);
        }
        List<LongVideoExportPlan.Part> parts=LongVideoExportPlan.segmented(plan.duration)
            ?LongVideoExportPlan.parts(plan)
            :Collections.singletonList(new LongVideoExportPlan.Part(1,0L,plan.duration));
        File folder=new File(workDir,renderClockKey(plan,scripts,parts));
        if(!folder.isDirectory()&&!folder.mkdirs())throw new IOException("Selective repair folder unavailable");
        File clock=makeClock(output.getParentFile()),sound=null;
        List<EditedMediaItem> video=new ArrayList<>(parts.size());
        lastPartsReused=0;
        lastPartsRegenerated=0;
        lastRecoveredScenes.clear();
        boolean canSliceExisting=existingMp4!=null&&existingMp4.isFile()&&existingMp4.length()>0L;
        boolean usedExistingSlice=false;
        try{
            for(int i=0;i<parts.size();i++){
                LongVideoExportPlan.Part part=parts.get(i);
                boolean isLastPart=(i==parts.size()-1);
                LocalFinalVideoService.check(cancel);
                File cachedDest=partFile(folder,part,"mp4");
                if(!affectedSet.contains(part.number)){
                    File reusable=findReusableVerifiedPart(workDir,folder,part,isLastPart,cancel);
                    if(reusable!=null){
                        lastPartsReused++;
                        video.add(new EditedMediaItem.Builder(MediaItem.fromUri(Uri.fromFile(reusable)))
                            .setRemoveAudio(true).setDurationUs(part.duration()*1000L).build());
                        verifiedParts=i+1;
                        progress.report("SELECTIVE_REUSED_CHECKPOINT_PART_"+part.number+"_OF_"+parts.size());
                        progress.report("LONG_VIDEO_VERIFIED_PARTS_"+verifiedParts+"_OF_"+parts.size());
                        continue;
                    }
                    if(canSliceExisting){
                        lastPartsReused++;
                        usedExistingSlice=true;
                        MediaItem slice=new MediaItem.Builder()
                            .setUri(Uri.fromFile(existingMp4))
                            .setClippingConfiguration(new MediaItem.ClippingConfiguration.Builder()
                                .setStartPositionMs(part.start)
                                .setEndPositionMs(part.end)
                                .build())
                            .build();
                        video.add(new EditedMediaItem.Builder(slice)
                            .setRemoveAudio(true).setDurationUs(part.duration()*1000L).build());
                        verifiedParts=i+1;
                        progress.report("SELECTIVE_REUSED_EXISTING_MP4_PART_"+part.number+"_OF_"+parts.size());
                        progress.report("LONG_VIDEO_VERIFIED_PARTS_"+verifiedParts+"_OF_"+parts.size());
                        continue;
                    }
                }
                // Re-render ONLY affected (or missing unaffected) part with bounded retries + thermal protection.
                File pending=partFile(folder,part,"pending.mp4");
                boolean partOk=false;
                String partErr="UNKNOWN";
                for(int attempt=0;attempt<=MAX_PART_RETRIES&&!partOk;attempt++){
                    boolean safeFallback=(attempt>=1);
                    thermalController.awaitSafeThermal("REPAIR_PART_"+part.number+"_A"+attempt,()->LocalFinalVideoService.check(cancel),progress::report);
                    progress.report(attempt==0
                        ? ("SELECTIVE_RENDERING_PART_"+part.number+"_OF_"+parts.size())
                        : ("SELECTIVE_RETRY_"+attempt+"_PART_"+part.number+"_OF_"+parts.size()));
                    try{
                        MediaItem image=new MediaItem.Builder().setUri(Uri.fromFile(clock)).setImageDurationMs(part.duration()).build();
                        EditedMediaItem item=new EditedMediaItem.Builder(image).setFrameRate(30).build();
                        Sample4ArtworkOverlay overlay=new Sample4ArtworkOverlay(
                            ctx,plan,effectiveArtwork,scripts,adaptiveScenes,timelines,ocrWarnings,embeddedResults,
                            wordAlignments,orderedWordAlignments,lastResolvedPages,lastResolvedScrollStarts,part.start,safeFallback);
                        Composition composition=new Composition.Builder(new EditedMediaItemSequence.Builder(Collections.singletonList(item)).build())
                            .setEffects(new Effects(Collections.emptyList(),Collections.singletonList(new OverlayEffect(
                                Collections.<TextureOverlay>singletonList(overlay))))).build();
                        run(composition,pending,part.duration(),cancel,
                            value->progress.report("REPAIR_PART_"+part.number+"_OF_"+parts.size()+"_"+value),
                            LongVideoExportPlan.VIDEO_BITRATE,false);
                        lastPeakHeapMb=Math.max(lastPeakHeapMb,Math.max(currentHeapUsedMb(),overlay.getPeakBitmapBytes()/(1024L*1024L)));
                        checkPart(pending,part,isLastPart,cancel);
                        List<Sample4EncodedVisualVerifier.SceneVerificationResult> partRes=verifyPartScenes(pending,part,plan,scripts,timelines,cancel);
                        if(allScenesPassed(partRes)){
                            commitPart(folder,part,pending,cancel);
                            lastPartsRegenerated++;
                            for(Sample4EncodedVisualVerifier.SceneVerificationResult sr:partRes)lastRecoveredScenes.add(sr.sceneNumber);
                            video.add(new EditedMediaItem.Builder(MediaItem.fromUri(Uri.fromFile(cachedDest)))
                                .setRemoveAudio(true).setDurationUs(part.duration()*1000L).build());
                            partOk=true;
                        }else{
                            Sample4EncodedVisualVerifier.SystemicFailureDiagnosis sys=
                                Sample4EncodedVisualVerifier.detectSystemicVerifierFailure(partRes);
                            if(sys.isSystemic){
                                throw new IOException(sys.failureClass+": Part "+part.number+" "+sys.reason);
                            }
                            partErr=summarizeFailures(partRes);
                            lastVerificationNotes.add("Repair Part "+part.number+" attempt "+attempt+" failed: "+partErr);
                        }
                    }finally{pending.delete();}
                }
                if(!partOk){
                    throw new IOException("SELECTIVE_REPAIR_PART_FAILED: Part "+part.number+" failed after "+(MAX_PART_RETRIES+1)+" attempts: "+partErr);
                }
                verifiedParts=i+1;
                progress.report("LONG_VIDEO_VERIFIED_PARTS_"+verifiedParts+"_OF_"+parts.size());
            }
            LocalFinalVideoService.check(cancel);
            progress.report("SELECTIVE_STITCHING_REPAIRED_MP4");
            sound=File.createTempFile("jarvis-sfx-",".wav",output.getParentFile());
            File masterAudio=File.createTempFile("jarvis-master-",".wav",output.getParentFile());
            MasterAudioVideoSync.MasterTimeline master=new MasterAudioVideoSync.MasterTimeline(plan.duration,0L);
            AudioInfo sfxInfo=new AudioInfo(Math.max(info.duration,master.masterDurationMs),info.rate,info.channels);
            try{
                sfx(sound,plan,sfxInfo,cancel,cues);
                mixMasterWithSceneMusic(voice,sound,masterAudio,sfxInfo,master,plan,scripts,cancel);
                MediaItem masterMedia=new MediaItem.Builder()
                    .setUri(Uri.fromFile(masterAudio))
                    .setClippingConfiguration(new MediaItem.ClippingConfiguration.Builder()
                        .setEndPositionMs(master.masterDurationMs).build())
                    .build();
                EditedMediaItem masterItem=new EditedMediaItem.Builder(masterMedia)
                    .setRemoveVideo(true).setDurationUs(master.masterDurationUs).build();
                boolean canTransmux=!usedExistingSlice;
                Composition merge=new Composition.Builder(new EditedMediaItemSequence.Builder(video).build(),
                    new EditedMediaItemSequence.Builder(masterItem).build())
                    .setTransmuxVideo(canTransmux).build();
                if(output.exists()&&!output.delete())throw new IOException("Cannot prepare repaired output MP4");
                run(merge,output,plan.duration,cancel,value->progress.report("SELECTIVE_JOIN_"+value),LongVideoExportPlan.VIDEO_BITRATE,canTransmux);
            }finally{masterAudio.delete();}
            MasterAudioVideoSync.inspectAndAlignMp4Sync(output,master,output.getParentFile());
            checkTracks(output,plan.duration);
            checkJoinedFrameClock(output,plan.duration,cancel);
            progress.report("LONG_VIDEO_VERIFYING_EVERY_ENCODED_SCENE");
            Sample4EncodedVisualVerifier.VerificationReport vr=checkNativeVisuals(output,plan,scripts,timelines,cancel,progress,parts,folder,effectiveArtwork,cues);
            lastEncodedVerificationReport=vr;
            return vr;
        }finally{clock.delete();if(sound!=null)sound.delete();}
    }
    private static List<Integer> sceneNumbersOf(LocalFinalEditPlan plan){
        List<Integer> nums=new ArrayList<>(plan.scenes.size());
        for(LocalFinalEditPlan.Scene s:plan.scenes)nums.add(s.number);
        return nums;
    }
    private List<Integer> fallbackScenes=Collections.emptyList();
    private Set<Integer> adaptiveScenes=Collections.emptySet();
    private Map<Integer,String> ocrWarnings=Collections.emptyMap();
    private Map<Integer,Sample4SourceTimeline> timelines=Collections.emptyMap();
    private List<Sample4ImageNormalizer.NormalizationMeta> normalizations=Collections.emptyList();
    private Map<Integer,Sample4EmbeddedTextHandler.HandlingResult> embeddedResults=Collections.emptyMap();
    private Sample4QualityReport qualityReport;
    private long lastPeakHeapMb;
    private long lastMeasuredAvDriftMs = -1L;
    private long lastAudioDurationMs = -1L;
    private long lastVideoDurationMs = -1L;
    private long lastRawPreTrimDriftMs = -1L;
    private int lastAacTrimmedPackets = 0;
    private int lastEncoderDelaySamples = 0;
    private int lastEncoderPaddingSamples = 0;
    private String lastAlignmentModel = "";
    private boolean lastAlignmentCacheHit = false;
    private String lastCacheValidationReason = "NONE";
    private String lastAlignmentFingerprint = "none";
    private double lastAvgAlignmentConfidence = 0.0;
    private double lastExactWordRatio = 0.0;
    private Map<Integer,Map<String,Sample4WordSyncPlan.AlignedSpan>> wordAlignments=Collections.emptyMap();
    private Map<Integer,List<Sample4WordAlignmentStore.AlignedWordEntry>> orderedWordAlignments=Collections.emptyMap();
    @Override public void setWordAlignments(Map<Integer,Map<String,Sample4WordSyncPlan.AlignedSpan>> alignments){
        wordAlignments=alignments!=null?alignments:Collections.emptyMap();
    }
    @Override public void setOrderedWordAlignments(Map<Integer,List<Sample4WordAlignmentStore.AlignedWordEntry>> ordered){
        orderedWordAlignments=ordered!=null?ordered:Collections.emptyMap();
    }
    @Override public void setAlignmentMetadata(String modelId,boolean cacheHit,double avgConfidence,double exactRatio){
        setAlignmentMetadata(modelId,cacheHit,cacheHit?"VALID":"NONE",cacheHit?modelId:"none",avgConfidence,exactRatio);
    }
    @Override public void setAlignmentMetadata(String modelId,boolean cacheHit,String validationReason,String fingerprint,double avgConfidence,double exactRatio){
        lastAlignmentModel=modelId!=null?modelId:"";
        lastAlignmentCacheHit=cacheHit;
        lastCacheValidationReason=validationReason!=null?validationReason:(cacheHit?"VALID":"NONE");
        lastAlignmentFingerprint=fingerprint!=null&&!fingerprint.isEmpty()?fingerprint:"none";
        lastAvgAlignmentConfidence=avgConfidence;
        lastExactWordRatio=exactRatio;
    }
    @Override public Map<Integer,Sample4SourceTimeline> sourceTimelines(){return timelines;}
    @Override public List<Sample4ImageNormalizer.NormalizationMeta> imageNormalizations(){return normalizations;}
    @Override public Map<Integer,Sample4EmbeddedTextHandler.HandlingResult> embeddedTextResults(){return embeddedResults;}
    @Override public Sample4QualityReport qualityReport(){return qualityReport;}
    @Override public long peakHeapMb(){return lastPeakHeapMb;}
    @Override public long measuredAvDriftMs(){return lastMeasuredAvDriftMs;}
    @Override public long audioDurationMs(){return lastAudioDurationMs;}
    @Override public long videoDurationMs(){return lastVideoDurationMs;}
    @Override public long rawPreTrimDriftMs(){return lastRawPreTrimDriftMs;}
    @Override public int aacTrimmedPackets(){return lastAacTrimmedPackets;}
    @Override public int encoderDelaySamples(){return lastEncoderDelaySamples;}
    @Override public int encoderPaddingSamples(){return lastEncoderPaddingSamples;}
    @Override public Map<Integer,String> artworkOcrWarnings(){return ocrWarnings;}
    @Override public Set<Integer> adaptiveArtworkScenes(){return adaptiveScenes;}
    @Override public List<Integer> artworkFallbackScenes(){return fallbackScenes;}
    private static long currentHeapUsedMb(){
        Runtime rt=Runtime.getRuntime();
        return Math.max(0L,(rt.totalMemory()-rt.freeMemory())/(1024L*1024L));
    }
    AndroidLocalFinalExporter(Context c){ctx=c.getApplicationContext();thermalController=new Sample4ThermalController(()->HindiAlignmentModelManager.readThermalStatus(ctx));}
    @Override public AudioInfo inspect(File audio)throws IOException{
        MediaExtractor x=new MediaExtractor();
        try{
            x.setDataSource(audio.getAbsolutePath());
            for(int i=0;i<x.getTrackCount();i++){
                MediaFormat f=x.getTrackFormat(i);String mime=f.getString(MediaFormat.KEY_MIME);
                if(mime==null||!mime.startsWith("audio/"))continue;
                long us=f.containsKey(MediaFormat.KEY_DURATION)?f.getLong(MediaFormat.KEY_DURATION):0;
                if(us<=0){
                    MediaMetadataRetriever r=new MediaMetadataRetriever();
                    try{r.setDataSource(audio.getAbsolutePath());us=1000L*Long.parseLong(r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION));}
                    finally{try{r.release();}catch(Exception ignored){}}
                }
                int rate=f.getInteger(MediaFormat.KEY_SAMPLE_RATE),channels=f.getInteger(MediaFormat.KEY_CHANNEL_COUNT);
                if(us<=0||rate<8000||rate>192000||channels<1||channels>2)throw new IOException("Unsupported voice-over format");
                if(us>LongVideoExportPlan.MAX_DURATION_MS*1000L)throw new IOException("Editor supports narration up to 30 minutes");
                return new AudioInfo(Math.round(us/1000.0),rate,channels);
            }
            throw new IOException("No audio track found");
        }catch(RuntimeException e){throw new IOException("Voice-over metadata could not be read",e);}
        finally{x.release();}
    }
    /** Local audio-only decode feeds compact RMS windows; never touches the original file or mix.
     * A decoder failure falls back to proportional script timing in the service. */
    @Override public Sample4NarrationClock narrationClock(File voice,AudioInfo info,Cancellation cancel)throws Exception{
        MediaExtractor extractor=new MediaExtractor();MediaCodec decoder=null;
        int windows=(int)((info.duration+Sample4NarrationClock.WINDOW_MS-1)/Sample4NarrationClock.WINDOW_MS)+1;
        double[] squares=new double[windows];int[] samples=new int[windows];
        try{
            extractor.setDataSource(voice.getAbsolutePath());
            MediaFormat source=null;
            for(int i=0;i<extractor.getTrackCount();i++){
                MediaFormat candidate=extractor.getTrackFormat(i);
                String mime=candidate.getString(MediaFormat.KEY_MIME);
                if(mime!=null&&mime.startsWith("audio/")){source=candidate;extractor.selectTrack(i);break;}
            }
            if(source==null)return null;
            decoder=MediaCodec.createDecoderByType(source.getString(MediaFormat.KEY_MIME));
            decoder.configure(source,null,null,0);decoder.start();
            int rate=info.rate,channels=info.channels,encoding=AudioFormat.ENCODING_PCM_16BIT;
            MediaCodec.BufferInfo bufferInfo=new MediaCodec.BufferInfo();
            boolean inputDone=false,outputDone=false;long firstPts=Long.MIN_VALUE;
            long deadline=SystemClock.elapsedRealtime()+Math.max(12000L,Math.min(
                LongVideoExportPlan.segmented(info.duration)?600000L:180000L,info.duration+15000L));
            while(!outputDone){
                LocalFinalVideoService.check(cancel);
                if(SystemClock.elapsedRealtime()>deadline)throw new IOException("Narration timing analysis timed out");
                if(!inputDone){
                    int idx=decoder.dequeueInputBuffer(5000);
                    if(idx>=0){
                        ByteBuffer in=decoder.getInputBuffer(idx);
                        if(in==null)throw new IOException("Audio decoder buffer unavailable");
                        in.clear();int size=extractor.readSampleData(in,0);
                        if(size<0){decoder.queueInputBuffer(idx,0,0,0,MediaCodec.BUFFER_FLAG_END_OF_STREAM);inputDone=true;}
                        else{decoder.queueInputBuffer(idx,0,size,Math.max(0,extractor.getSampleTime()),0);extractor.advance();}
                    }
                }
                int idx=decoder.dequeueOutputBuffer(bufferInfo,5000);
                if(idx==MediaCodec.INFO_OUTPUT_FORMAT_CHANGED){
                    MediaFormat f=decoder.getOutputFormat();rate=f.getInteger(MediaFormat.KEY_SAMPLE_RATE);
                    channels=f.getInteger(MediaFormat.KEY_CHANNEL_COUNT);
                    encoding=f.containsKey(MediaFormat.KEY_PCM_ENCODING)?f.getInteger(MediaFormat.KEY_PCM_ENCODING):AudioFormat.ENCODING_PCM_16BIT;
                    if(rate<=0||channels<1||channels>8||(encoding!=AudioFormat.ENCODING_PCM_16BIT&&encoding!=AudioFormat.ENCODING_PCM_FLOAT))return null;
                }else if(idx>=0){
                    try{
                        ByteBuffer out=decoder.getOutputBuffer(idx);
                        if(out!=null&&bufferInfo.size>0){
                            out.order(ByteOrder.nativeOrder());out.position(bufferInfo.offset);out.limit(bufferInfo.offset+bufferInfo.size);
                            if(firstPts==Long.MIN_VALUE)firstPts=bufferInfo.presentationTimeUs;
                            long baseUs=Math.max(0,bufferInfo.presentationTimeUs-firstPts);
                            int sampleBytes=encoding==AudioFormat.ENCODING_PCM_FLOAT?4:2;
                            int frame=0;
                            while(out.remaining()>=channels*sampleBytes){
                                int window=(int)((baseUs+frame*1000000L/rate)/(Sample4NarrationClock.WINDOW_MS*1000L));
                                if(window>=windows)break;
                                double energy=0;
                                for(int ch=0;ch<channels;ch++){
                                    float v=sampleBytes==4?out.getFloat():out.getShort()/32768f;
                                    if(Float.isFinite(v))energy+=v*v;
                                }
                                squares[window]+=energy/channels;samples[window]++;frame++;
                            }
                        }
                        outputDone=(bufferInfo.flags&MediaCodec.BUFFER_FLAG_END_OF_STREAM)!=0;
                    }finally{decoder.releaseOutputBuffer(idx,false);}
                }
            }
            float[] levels=new float[windows];int covered=0;
            for(int i=0;i<windows;i++)if(samples[i]>0){levels[i]=(float)Math.sqrt(squares[i]/samples[i]);covered++;}
            if(covered<windows*.8)return null;
            Sample4NarrationClock clock=new Sample4NarrationClock(levels);
            return clock.usable()?clock:null;
        }finally{
            if(decoder!=null){try{decoder.stop();}catch(Exception ignored){}try{decoder.release();}catch(Exception ignored){}}
            extractor.release();
        }
    }
    @Override public boolean usesSample4Pages(){return true;}
    @Override public void exportArtwork(List<File> clips,List<File> artwork,List<String> scripts,File voice,AudioInfo info,
                                      LocalFinalEditPlan plan,File output,Cancellation cancel,Progress progress)throws Exception{
        exportArtworkCheckpointed(clips,artwork,scripts,voice,info,plan,output,null,cancel,progress);
    }
    @Override public void exportArtworkCheckpointed(List<File> clips,List<File> artwork,List<String> scripts,File voice,AudioInfo info,
                                      LocalFinalEditPlan plan,File output,File checkpoints,Cancellation cancel,Progress progress)throws Exception{
        exportArtworkCheckpointed(clips,artwork,scripts,voice,info,plan,output,checkpoints,null,cancel,progress);
    }
    @Override public void exportArtworkCheckpointed(List<File> clips,List<File> artwork,List<String> scripts,File voice,AudioInfo info,
                                      LocalFinalEditPlan plan,File output,File checkpoints,File normalizedDir,Cancellation cancel,Progress progress)throws Exception{
        verifyIntroArtwork=true;
        verifiedParts=0;
        progress.report("SAMPLE4_PREPARING_SCRIPT_SKETCH_BEATS");
        fallbackScenes=Collections.emptyList();adaptiveScenes=Collections.emptySet();ocrWarnings=Collections.emptyMap();timelines=Collections.emptyMap();normalizations=Collections.emptyList();embeddedResults=Collections.emptyMap();qualityReport=null;
        LocalFinalVideoService.check(cancel);
        File normDir=normalizedDir!=null?normalizedDir
            :(checkpoints!=null&&checkpoints.getParentFile()!=null?new File(checkpoints.getParentFile(),"native_normalized")
            :new File(output.getParentFile(),"native_normalized"));
        progress.report("SAMPLE4_CHECKING_DETAILED_SCRIPT_ILLUSTRATIONS");
        Sample4AdaptiveArtwork.Prepared prepared=Sample4AdaptiveArtwork.prepare(
            artwork,scripts,plan,normDir,cancel,progress,wordAlignments,orderedWordAlignments);
        adaptiveScenes=prepared.accepted;
        ocrWarnings=prepared.ocrWarnings;timelines=prepared.timelines;normalizations=prepared.normalizations;embeddedResults=prepared.embeddedResults;
        qualityReport=Sample4QualityReport.evaluate(plan,scripts,ocrWarnings,embeddedResults,timelines,wordAlignments,orderedWordAlignments);
        int normalizedCount=0;
        for(Sample4ImageNormalizer.NormalizationMeta nm:normalizations)if(nm.wasNormalized())normalizedCount++;
        if(normalizedCount>0)progress.report("SAMPLE4_NORMALIZED_"+normalizedCount+"_OF_"+scripts.size()+"_IMAGES_TO_1920x1080_ORIGINALS_PRESERVED");
        if(!ocrWarnings.isEmpty())progress.report("SAMPLE4_OCR_ADVISORY_ORIGINAL_ARTWORK_RETAINED_SCENES_"+ocrWarnings.keySet());
        List<Integer> embeddedScenes=new ArrayList<>();
        int cleanedCount=0;
        for(Map.Entry<Integer,Sample4EmbeddedTextHandler.HandlingResult> e:embeddedResults.entrySet()){
            if(e.getValue().suppressDuplicateNativeLabel)embeddedScenes.add(e.getKey());
            if(Sample4EmbeddedTextHandler.ACTION_SAFE_MARGIN_CLEANED.equals(e.getValue().action))cleanedCount++;
        }
        if(cleanedCount>0)progress.report("SAMPLE3D_SAFE_MARGIN_CLEANED_DERIVATIVES_"+cleanedCount);
        if(!embeddedScenes.isEmpty())progress.report("SAMPLE3D_EMBEDDED_TEXT_SUPPRESSED_DUPLICATE_LABELS_SCENES_"+embeddedScenes);
        progress.report("SAMPLE3D_V17_1028_READY_"+qualityReport.passedScenes+"_OF_"+qualityReport.totalScenes+"_"+qualityReport.primaryAlignmentMode);
        fallbackScenes=Collections.unmodifiableList(new ArrayList<>(new TreeSet<>(prepared.rejected)));
        LocalFinalVideoService.check(cancel);
        Sample4PreflightScheduler.PreflightReport preflight=Sample4PreflightScheduler.validateAndResolve(
            plan,scripts,wordAlignments,orderedWordAlignments,timelines);
        lastPreflightReport=preflight;
        lastResolvedPages=preflight.resolvedPages;
        lastResolvedScrollStarts=preflight.resolvedScrollStarts;
        timelines=preflight.resolvedTimelines;
        if(qualityReport!=null){
            qualityReport=qualityReport.withPreflightReport(preflight);
        }
        if(!preflight.isReadyToEncode()){
            throw new IOException("PREFLIGHT_TIMELINE_ERROR: "+preflight.remainingUnresolvedErrors+" unresolved errors: "+preflight.unresolvedDetails);
        }
        lastAuthoritativeTimelineJson=Sample4AuthoritativeTimeline.buildJson(
            plan,scripts,preflight,timelines,embeddedResults,
            Sample4PagePlan.MODE,lastAlignmentFingerprint,
            qualityReport!=null?qualityReport.primaryAlignmentMode:"");
        loadedAuthTimeline=Sample4AuthoritativeTimeline.loadFromFinalMeta(
            new org.json.JSONObject().put("authoritativeTimeline",lastAuthoritativeTimelineJson),
            sceneNumbersOf(plan));
        progress.report("SAMPLE4_PREFLIGHT_OK_"+preflight.totalScenesValidated
            +"_CORRECTED_"+preflight.automaticallyCorrectedScenes
            +"_CLEANCUT_"+preflight.cleanCutFallbackCount);
        List<File> effectiveArtwork=prepared.effectiveImages.size()==artwork.size()?prepared.effectiveImages:artwork;
        List<SoundEffectSynthesizer.SfxCue> cues=LocalFinalVideoService.nativePageSfxCues(plan,scripts,adaptiveScenes,timelines);
        long exportStartedMs=SystemClock.elapsedRealtime();
        lastPeakHeapMb=currentHeapUsedMb();
        lastMeasuredAvDriftMs=-1L;
        lastAudioDurationMs=-1L;
        lastVideoDurationMs=-1L;
        lastRawPreTrimDriftMs=-1L;
        lastAacTrimmedPackets=0;
        lastEncoderDelaySamples=0;
        lastEncoderPaddingSamples=0;
        MasterAudioVideoSync.MasterTimeline master=new MasterAudioVideoSync.MasterTimeline(plan.duration,0L);
        Sample4ArtworkOverlay singlePassOverlay=null;
        if(LongVideoExportPlan.segmented(info.duration)&&checkpoints!=null){
            exportLongArtwork(effectiveArtwork,scripts,voice,info,plan,output,checkpoints,cancel,progress,cues);
        }else{
            singlePassOverlay=new Sample4ArtworkOverlay(ctx,plan,effectiveArtwork,scripts,adaptiveScenes,timelines,ocrWarnings,embeddedResults,wordAlignments,orderedWordAlignments,lastResolvedPages,lastResolvedScrollStarts,0L);
            exportInternal(clips,voice,info,plan,output,cancel,progress,scripts,singlePassOverlay,cues);
        }
        lastPeakHeapMb=Math.max(lastPeakHeapMb,currentHeapUsedMb());
        MasterAudioVideoSync.SyncReport syncReport=MasterAudioVideoSync.inspectAndAlignMp4Sync(output,master,output.getParentFile());
        lastMeasuredAvDriftMs=syncReport.driftMs;
        lastAudioDurationMs=syncReport.audioDurationMs;
        lastVideoDurationMs=syncReport.videoDurationMs;
        lastRawPreTrimDriftMs=syncReport.rawPreTrimDriftMs;
        lastAacTrimmedPackets=syncReport.trimmedTrailingAacPackets;
        lastEncoderDelaySamples=syncReport.encoderDelaySamples;
        lastEncoderPaddingSamples=syncReport.encoderPaddingSamples;
        long freeMb=output.getParentFile()!=null?output.getParentFile().getUsableSpace()/(1024L*1024L):0L;
        long elapsedMs=Math.max(0L,SystemClock.elapsedRealtime()-exportStartedMs);
        String thermal=HindiAlignmentModelManager.readThermalStatus(ctx);
        long finalHoldMs=Math.max(0L,plan.duration-info.duration);
        if(qualityReport!=null){
            if(singlePassOverlay!=null){
                qualityReport=qualityReport.withRenderedFrameTraces(singlePassOverlay.getRenderedTraces());
            }else if(!lastLongRenderedTraces.isEmpty()){
                qualityReport=qualityReport.withRenderedFrameTraces(lastLongRenderedTraces);
            }
            if(lastEncodedVerificationReport!=null){
                qualityReport=qualityReport.withEncodedVerificationReport(lastEncodedVerificationReport);
            }
            qualityReport=qualityReport
                .withPreflightReport(lastPreflightReport)
                .withPackageVersion(
                    JarvisVersionInfo.resolvePackageVersionCode(ctx),
                    JarvisVersionInfo.resolvePackageVersionName(ctx)
                )
                .withSyncAndAlignmentMetrics(
                    lastPeakHeapMb,freeMb,elapsedMs,syncReport,
                    lastAlignmentModel,lastAlignmentCacheHit,lastCacheValidationReason,
                    lastAvgAlignmentConfidence,lastExactWordRatio,
                    finalHoldMs,thermal
                );
        }
    }
    private static final int MAX_PART_RETRIES=2;
    private Sample4PreflightScheduler.PreflightReport lastPreflightReport;
    private Sample4EncodedVisualVerifier.VerificationReport lastEncodedVerificationReport;
    private Sample4YuvColorConverter.ColorMetadata lastCalibratedColorMeta=Sample4YuvColorConverter.ColorMetadata.unknown();
    private String lastCalibrationStatus=Sample4EncodedVisualVerifier.CALIBRATION_NOT_RUN;
    private boolean lastCalibrationPassed=false;
    private Map<Integer,Sample4MotionPlan.Page> lastResolvedPages=Collections.emptyMap();
    private Map<Integer,Long> lastResolvedScrollStarts=Collections.emptyMap();
    private final Map<Integer,Sample4ArtworkOverlay.SceneTrace> lastLongRenderedTraces=new java.util.TreeMap<>();
    private final Sample4ThermalController thermalController;
    private int lastPartsReused=0;
    private int lastPartsRegenerated=0;
    private final Set<Integer> lastRecoveredScenes=new TreeSet<>();
    private final List<String> lastVerificationNotes=new ArrayList<>();
    @Override public void export(List<File> clips,File voice,AudioInfo info,LocalFinalEditPlan plan,File output,Cancellation cancel,Progress progress)throws Exception{
        exportInternal(clips,voice,info,plan,output,cancel,progress,Collections.emptyList(),new Captions(plan),LocalFinalVideoService.buildSample4SfxCues(plan));
    }
    /** The directory is already bound to verified original audio, script, and
     * ordered artwork SHA-256 by LocalFinalVideoService. Additionally bind each
     * cached video stream to the exact global native visual clock, Vosk alignment fingerprint,
     * APK version, typography spec, and encoder settings. */
    private String renderClockKey(LocalFinalEditPlan plan,List<String> scripts,List<LongVideoExportPlan.Part> parts){
        StringBuilder key=new StringBuilder("sample4-long-global-v7-1021|").append(Sample4PagePlan.MODE)
            .append('|').append(Sample4Typography.checkpointFingerprint())
            .append('|').append(lastAlignmentFingerprint)
            .append('|').append(Sample4IntroArtwork.POLICY)
            .append('|').append(LongVideoExportPlan.VIDEO_BITRATE).append('|').append(plan.duration);
        for(LongVideoExportPlan.Part part:parts)key.append('|').append(part.start).append(':').append(part.end);
        for(int i=0;i<plan.scenes.size();i++){
            LocalFinalEditPlan.Scene scene=plan.scenes.get(i);
            boolean isFinal=i==plan.scenes.size()-1;
            Sample4MotionPlan.Page preResolved=lastResolvedPages.get(scene.number);
            Sample4MotionPlan.Page page=preResolved!=null?preResolved:Sample4MotionPlan.create(scene,scripts.get(i),
                wordAlignments.get(scene.number),orderedWordAlignments.get(scene.number),isFinal);
            Long resScroll=lastResolvedScrollStarts.get(scene.number);
            long scrollStart=resScroll!=null?resScroll:Sample4PagePlan.scrollStart(scene,isFinal,Sample4PagePlan.authoritativeSpeechEnd(scene,page));
            key.append('|').append(scene.number).append(':').append(scene.start).append(':').append(scene.end)
                .append(':').append(scene.speechStart()).append(':').append(scene.speechEnd()).append(':')
                .append(scrollStart).append(':').append(page.headingAt);
            for(Sample4MotionPlan.Beat beat:page.beats)key.append(';').append(beat.start).append(':')
                .append(beat.fillEnd).append(':').append(beat.labelAt).append(':').append(beat.phraseEnd);
            Sample4SourceTimeline clock=timelines.get(scene.number);
            if(clock!=null){
                for(long at:clock.labelAt)key.append('@').append(at);
                for(Sample4SourceTimeline.Reveal reveal:clock.reveals)key.append('/').append(reveal.start).append(':').append(reveal.end);
            }
        }
        return ProjectRepository.computeSha256Hex(key.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }
    private static File partFile(File folder,LongVideoExportPlan.Part part,String extension){
        return new File(folder,String.format(Locale.ROOT,"part-%03d.%s",part.number,extension));
    }
    private static File makeClock(File directory)throws IOException{
        File clock=File.createTempFile("jarvis-clock-",".png",directory);
        boolean ok=false;
        Bitmap blank=Bitmap.createBitmap(1920,1080,Bitmap.Config.ARGB_8888);
        try(FileOutputStream out=new FileOutputStream(clock)){
            blank.eraseColor(Color.WHITE);
            if(!blank.compress(Bitmap.CompressFormat.PNG,100,out))throw new IOException("Cannot create frame clock");
            ok=true;
        }finally{blank.recycle();if(!ok)clock.delete();}
        return clock;
    }
    /** Check every video-only checkpoint's codec, dimensions, length, sample
     * count, start keyframe and file digest; incomplete writes never qualify. */
    private static void checkPart(File f,LongVideoExportPlan.Part part,boolean last,Cancellation cancel)throws Exception{
        MediaExtractor extractor=new MediaExtractor();
        try{
            extractor.setDataSource(f.getAbsolutePath());
            if(extractor.getTrackCount()!=1)throw new IOException("Render part is not video-only");
            MediaFormat m=extractor.getTrackFormat(0);
            if(!"video/avc".equals(m.getString(MediaFormat.KEY_MIME))||
                m.getInteger(MediaFormat.KEY_WIDTH)!=1920||m.getInteger(MediaFormat.KEY_HEIGHT)!=1080||
                !m.containsKey(MediaFormat.KEY_DURATION)||
                Math.abs(m.getLong(MediaFormat.KEY_DURATION)-part.duration()*1000L)>67_000)
                throw new IOException("Render part format/duration mismatch: "+part.number);
            extractor.selectTrack(0);
            long frames=0,min=Long.MAX_VALUE,max=-1;
            while(extractor.getSampleTrackIndex()>=0){
                if((frames&255)==0)LocalFinalVideoService.check(cancel);
                long pts=extractor.getSampleTime();
                if(frames==0&&(extractor.getSampleFlags()&MediaExtractor.SAMPLE_FLAG_SYNC)==0)
                    throw new IOException("Render part must start with a keyframe");
                min=Math.min(min,pts);max=Math.max(max,pts);frames++;
                extractor.advance();
            }
            if(frames<=0||Math.abs(frames-part.frames())>(last?1:0)||min<0||min>34_000||
                Math.abs(max-(part.frames()-1)*1_000_000L/30)>67_000)
                throw new IOException("Render part frame clock mismatch: "+part.number+" ("+frames+"/"+part.frames()+")");
        }finally{extractor.release();}
    }
    private static boolean verifiedPart(File folder,LongVideoExportPlan.Part part,boolean last,Cancellation cancel)throws InterruptedException{
        File f=partFile(folder,part,"mp4"),sha=partFile(folder,part,"sha256");
        if(!f.isFile()||!sha.isFile()||sha.length()!=64)return false;
        try{
            String expected;
            try(BufferedReader r=new BufferedReader(new InputStreamReader(new FileInputStream(sha),java.nio.charset.StandardCharsets.US_ASCII))){
                expected=r.readLine();
            }
            if(expected==null||!expected.matches("[0-9a-f]{64}")||!expected.equals(ProjectRepository.computeSha256Hex(f)))return false;
            checkPart(f,part,last,cancel);return true;
        }catch(InterruptedException e){throw e;}
        catch(Exception invalid){return false;}
    }
    /** Searches the active checkpoint folder first, then sibling SHA-named folders under workDir,
     * so valid unaffected legacy render parts (e.g. Part 5) are reused directly without re-encoding. */
    private static File findReusableVerifiedPart(File workDir,File currentFolder,
                                                 LongVideoExportPlan.Part part,boolean last,
                                                 Cancellation cancel)throws InterruptedException{
        if(verifiedPart(currentFolder,part,last,cancel)){
            return partFile(currentFolder,part,"mp4");
        }
        File[] candidates=workDir!=null?workDir.listFiles():null;
        if(candidates==null)return null;
        for(File dir:candidates){
            if(dir==null||!dir.isDirectory()||dir.equals(currentFolder))continue;
            if(!dir.getName().matches("[0-9a-f]{64}"))continue;
            if(verifiedPart(dir,part,last,cancel)){
                return partFile(dir,part,"mp4");
            }
        }
        return null;
    }
    private static void commitPart(File folder,LongVideoExportPlan.Part part,File pending,Cancellation cancel)throws Exception{
        String sha=ProjectRepository.computeSha256Hex(pending);LocalFinalVideoService.check(cancel);
        File dest=partFile(folder,part,"mp4"),stamp=partFile(folder,part,"sha256"),tempStamp=partFile(folder,part,"pending.sha256");
        if(stamp.exists()&&!stamp.delete())throw new IOException("Cannot invalidate old render checkpoint");
        if(dest.exists()&&!dest.delete())throw new IOException("Cannot replace invalid render part");
        if(!pending.renameTo(dest))throw new IOException("Cannot commit video part");
        try(FileOutputStream out=new FileOutputStream(tempStamp)){
            out.write(sha.getBytes(java.nio.charset.StandardCharsets.US_ASCII));out.getFD().sync();
        }
        if(!tempStamp.renameTo(stamp))throw new IOException("Cannot commit render part digest");
    }
    private void exportLongArtwork(List<File> artwork,List<String> scripts,File voice,AudioInfo info,
                                    LocalFinalEditPlan plan,File output,File checkpoints,Cancellation cancel,Progress progress,
                                    List<SoundEffectSynthesizer.SfxCue> cues)throws Exception{
        List<LongVideoExportPlan.Part> parts=LongVideoExportPlan.parts(plan);
        File folder=new File(checkpoints,renderClockKey(plan,scripts,parts));
        if(!folder.isDirectory()&&!folder.mkdirs())throw new IOException("Long-video checkpoint storage unavailable");
        // V1023: Mandatory hardware decoder color calibration before reusing/rendering/verifying parts.
        AndroidDecoderCalibrator.CalibrationResult calRes=
            AndroidDecoderCalibrator.ensureCalibrated(ctx,checkpoints,cancel,progress);
        lastCalibrationStatus=calRes.status;
        lastCalibrationPassed=calRes.passed;
        lastCalibratedColorMeta=calRes.colorMetadata;
        lastVerificationNotes.clear();
        lastVerificationNotes.add("Calibration: "+calRes.status+(calRes.fromCache?" (CACHED)":"")+" "+calRes.diagnostic);
        if(!calRes.passed){
            lastEncodedVerificationReport=new Sample4EncodedVisualVerifier.VerificationReport(
                Sample4EncodedVisualVerifier.VERIFIER_VERSION,Sample4QualityReport.TIMING_BASIS_RENDERED,
                0,0,0,0,0,thermalController.getPauseCount(),1,false,
                calRes.status,calRes.colorMetadata.rangeBasis,
                Sample4EncodedVisualVerifier.FAIL_CLASS_DECODER_CALIBRATION,true,
                0,0,0,0,0,0,0,lastVerificationNotes
            );
            throw new IOException(Sample4EncodedVisualVerifier.FAIL_CLASS_DECODER_CALIBRATION
                +": Stopped before long-video rendering (verified parts preserved): "+calRes.diagnostic);
        }
        boolean[] cached=new boolean[parts.size()];long remaining=0;
        for(int i=0;i<parts.size();i++){
            LocalFinalVideoService.check(cancel);
            LongVideoExportPlan.Part part=parts.get(i);
            progress.report("LONG_VIDEO_CHECKING_PART_"+part.number+"_OF_"+parts.size());
            cached[i]=verifiedPart(folder,part,i==parts.size()-1,cancel);
            if(!cached[i]){
                for(String suffix:new String[]{"mp4","sha256","pending.mp4","pending.sha256"}){
                    File stale=partFile(folder,part,suffix);if(stale.exists()&&!stale.delete())throw new IOException("Cannot remove invalid render checkpoint");
                }
                remaining+=LongVideoExportPlan.estimatedMp4Bytes(part.duration());
            }
        }
        long target=LongVideoExportPlan.estimatedMp4Bytes(info.duration);
        long wavBytes=Math.round(info.duration*info.rate/1000.0)*2L*info.channels+44;
        // Internal output and its verified saved copy may coexist; after commit
        // chunks are deleted before Gallery publication. Account for full SFX WAV.
        long required=remaining+2*target+wavBytes+128L*1024*1024;
        long available=folder.getUsableSpace();
        if(available>0&&available<required)
            throw new IOException("Long-video storage: need about "+((required+1048575)/1048576)+" MiB free; available "+(available/1048576)+" MiB. Verified parts retained; free space and Resume.");
        File clock=makeClock(output.getParentFile()),sound=null;
        List<EditedMediaItem> video=new ArrayList<>();
        long partsStartMs=SystemClock.elapsedRealtime();
        long renderedMediaMs=0L;
        lastPartsReused=0;
        lastPartsRegenerated=0;
        lastRecoveredScenes.clear();
        lastEncodedVerificationReport=null;
        File diagDir=new File(checkpoints,"verifier_diagnostics");
        try{
            for(int i=0;i<parts.size();i++){
                final LongVideoExportPlan.Part part=parts.get(i);
                LocalFinalVideoService.check(cancel);
                File dest=partFile(folder,part,"mp4");
                boolean isLastPart=(i==parts.size()-1);
                boolean partVerified=false;
                if(cached[i]){
                    // Audit & pixel-verify cached part before reusing so compatible V1021 parts are preserved!
                    thermalController.awaitSafeThermal("VERIFY_PART_"+part.number,()->LocalFinalVideoService.check(cancel),progress::report);
                    List<Sample4EncodedVisualVerifier.SceneVerificationResult> cachedRes=verifyPartScenes(dest,part,plan,scripts,timelines,cancel);
                    if(allScenesPassed(cachedRes)){
                        partVerified=true;
                        lastPartsReused++;
                        progress.report("LONG_VIDEO_REUSED_VERIFIED_PART_"+part.number+"_OF_"+parts.size());
                    }else{
                        Sample4EncodedVisualVerifier.SystemicFailureDiagnosis sys=
                            Sample4EncodedVisualVerifier.detectSystemicVerifierFailure(cachedRes);
                        if(sys.isSystemic){
                            String refNote=captureSystemicDiagnostics(dest,part.start,cachedRes,diagDir,progress);
                            lastVerificationNotes.add(sys.failureClass+": "+sys.reason+refNote);
                            throw new IOException(sys.failureClass+": Part "+part.number+" "+sys.reason+refNote
                                +" (compatible parts retained; no re-render attempted)");
                        }
                        lastVerificationNotes.add("Part "+part.number+" cached pixels failed ("+summarizeFailures(cachedRes)+"); selective regen");
                        progress.report("SAMPLE4_PART_RECOVERY_INVALID_PART_"+part.number);
                        cached[i]=false;
                    }
                }
                if(!partVerified){
                    int attempt=0;
                    String lastFailure="UNKNOWN";
                    while(!partVerified&&attempt<=MAX_PART_RETRIES){
                        LocalFinalVideoService.check(cancel);
                        boolean useDeterministicFallback=(attempt>=1);
                        // Hysteresis thermal protection before each heavy encoding/recovery attempt.
                        thermalController.awaitSafeThermal("PART_"+part.number+"_A"+attempt,()->LocalFinalVideoService.check(cancel),progress::report);
                        File pending=partFile(folder,part,"pending.mp4");
                        progress.report(attempt==0
                            ? ("LONG_VIDEO_RENDERING_PART_"+part.number+"_OF_"+parts.size())
                            : ("SAMPLE4_PART_RECOVERY_RETRY_"+attempt+"_PART_"+part.number+"_FALLBACK_"+(useDeterministicFallback?"SAFE":"NORMAL")));
                        try{
                            MediaItem image=new MediaItem.Builder().setUri(Uri.fromFile(clock)).setImageDurationMs(part.duration()).build();
                            EditedMediaItem item=new EditedMediaItem.Builder(image).setFrameRate(30).build();
                            Sample4ArtworkOverlay overlay=new Sample4ArtworkOverlay(ctx,plan,artwork,scripts,adaptiveScenes,timelines,ocrWarnings,embeddedResults,wordAlignments,orderedWordAlignments,lastResolvedPages,lastResolvedScrollStarts,part.start,useDeterministicFallback);
                            Composition composition=new Composition.Builder(new EditedMediaItemSequence.Builder(Collections.singletonList(item)).build())
                                .setEffects(new Effects(Collections.emptyList(),Collections.singletonList(new OverlayEffect(
                                    Collections.<TextureOverlay>singletonList(overlay))))).build();
                            run(composition,pending,part.duration(),cancel,value->progress.report("PART_"+part.number+"_OF_"+parts.size()+"_"+value),
                                LongVideoExportPlan.VIDEO_BITRATE,false);
                            lastPeakHeapMb=Math.max(lastPeakHeapMb,Math.max(currentHeapUsedMb(),overlay.getPeakBitmapBytes()/(1024L*1024L)));
                            lastLongRenderedTraces.putAll(overlay.getRenderedTraces());
                            overlay=null;
                            checkPart(pending,part,isLastPart,cancel);
                            List<Sample4EncodedVisualVerifier.SceneVerificationResult> partRes=verifyPartScenes(pending,part,plan,scripts,timelines,cancel);
                            if(allScenesPassed(partRes)){
                                commitPart(folder,part,pending,cancel);
                                lastPartsRegenerated++;
                                if(attempt>0){
                                    for(Sample4EncodedVisualVerifier.SceneVerificationResult sr:partRes){
                                        lastRecoveredScenes.add(sr.sceneNumber);
                                    }
                                    lastVerificationNotes.add("Part "+part.number+" recovered on retry "+attempt+" (deterministicFallback="+useDeterministicFallback+")");
                                }
                                partVerified=true;
                                renderedMediaMs+=part.duration();
                                long elapsedPartsMs=Math.max(1L,SystemClock.elapsedRealtime()-partsStartMs);
                                long etaSec=LongVideoExportPlan.estimateRemainingSec(part.end,plan.duration,elapsedPartsMs);
                                double speedFps=LongVideoExportPlan.renderSpeedFps(renderedMediaMs,elapsedPartsMs);
                                int doneScenes=0,curScene=1;
                                for(LocalFinalEditPlan.Scene sc:plan.scenes){
                                    if(sc.end<=part.end)doneScenes++;
                                    if(sc.start<=part.end)curScene=sc.number;
                                }
                                int pct=Math.min(100,Math.max(0,(int)Math.round(part.end*100.0/Math.max(1L,plan.duration))));
                                progress.report("LONG_VIDEO_SCENE_"+curScene+"_DONE_"+doneScenes+"_OF_"+plan.scenes.size()
                                    +"_"+pct+"%_ELAPSED_"+(elapsedPartsMs/1000L)+"S_ETA_"+Math.max(0L,etaSec)+"S");
                                if(etaSec>=0L){
                                    progress.report("LONG_VIDEO_SPEED_"+Math.round(speedFps)+"FPS_ETA_"+etaSec+"S");
                                }
                                System.gc();
                            }else{
                                Sample4EncodedVisualVerifier.SystemicFailureDiagnosis sys=
                                    Sample4EncodedVisualVerifier.detectSystemicVerifierFailure(partRes);
                                if(sys.isSystemic){
                                    String refNote=captureSystemicDiagnostics(pending,part.start,partRes,diagDir,progress);
                                    lastVerificationNotes.add(sys.failureClass+": "+sys.reason+refNote);
                                    throw new IOException(sys.failureClass+": Part "+part.number+" "+sys.reason+refNote
                                        +" (halting without further re-renders)");
                                }
                                lastFailure=summarizeFailures(partRes);
                                for(Sample4EncodedVisualVerifier.SceneVerificationResult sr:partRes){
                                    if(!sr.passed())lastRecoveredScenes.add(sr.sceneNumber);
                                }
                                lastVerificationNotes.add("Part "+part.number+" attempt "+attempt+" failed: "+lastFailure);
                                attempt++;
                            }
                        }finally{pending.delete();}
                    }
                    if(!partVerified){
                        throw new IOException("SAMPLE4_PART_RECOVERY_EXHAUSTED: Part "+part.number+" failed after "+(MAX_PART_RETRIES+1)+" attempts: "+lastFailure);
                    }
                }
                verifiedParts=i+1;
                video.add(new EditedMediaItem.Builder(MediaItem.fromUri(Uri.fromFile(dest)))
                    .setRemoveAudio(true).setDurationUs(part.duration()*1000L).build());
                progress.report("LONG_VIDEO_VERIFIED_PARTS_"+verifiedParts+"_OF_"+parts.size());
            }
            LocalFinalVideoService.check(cancel);
            thermalController.awaitSafeThermal("JOIN_PARTS",()->LocalFinalVideoService.check(cancel),progress::report);
            progress.report("LONG_VIDEO_PREPARING_CONTINUOUS_ORIGINAL_AUDIO_AND_SFX");
            sound=File.createTempFile("jarvis-sfx-",".wav",output.getParentFile());
            File masterAudio=File.createTempFile("jarvis-master-",".wav",output.getParentFile());
            MasterAudioVideoSync.MasterTimeline longMaster=new MasterAudioVideoSync.MasterTimeline(plan.duration,0L);
            AudioInfo sfxInfo=new AudioInfo(Math.max(info.duration,longMaster.masterDurationMs),info.rate,info.channels);
            try{
                sfx(sound,plan,sfxInfo,cancel,cues);
                mixMasterWithSceneMusic(voice,sound,masterAudio,sfxInfo,longMaster,plan,scripts,cancel);
                MediaItem masterMedia=new MediaItem.Builder()
                    .setUri(Uri.fromFile(masterAudio))
                    .setClippingConfiguration(new MediaItem.ClippingConfiguration.Builder()
                        .setEndPositionMs(longMaster.masterDurationMs).build())
                    .build();
                EditedMediaItem masterItem=new EditedMediaItem.Builder(masterMedia)
                    .setRemoveVideo(true).setDurationUs(longMaster.masterDurationUs).build();
                // Single sample-accurate pre-mixed master audio (VO 100% + SFX 15% + optional scene BGM).
                // Video chunks are copied in order without re-encoding or artificial gaps.
                Composition merge=new Composition.Builder(new EditedMediaItemSequence.Builder(video).build(),
                    new EditedMediaItemSequence.Builder(masterItem).build())
                    .setTransmuxVideo(true).build();
                if(output.exists()&&!output.delete())throw new IOException("Cannot prepare final long-video output");
                progress.report("LONG_VIDEO_JOINING_VERIFIED_PARTS");
                run(merge,output,plan.duration,cancel,value->progress.report("LONG_VIDEO_JOIN_"+value),LongVideoExportPlan.VIDEO_BITRATE,true);
            }finally{masterAudio.delete();}
            MasterAudioVideoSync.inspectAndAlignMp4Sync(output,longMaster,output.getParentFile());
            checkTracks(output,plan.duration);
            checkJoinedFrameClock(output,plan.duration,cancel);
            progress.report("LONG_VIDEO_VERIFYING_EVERY_ENCODED_SCENE");
            Sample4EncodedVisualVerifier.VerificationReport vr=checkNativeVisuals(output,plan,scripts,timelines,cancel,progress,parts,folder,artwork,cues);
            lastEncodedVerificationReport=vr;
            if(!vr.finalMp4Verified){
                throw new IOException("SAMPLE4_ENCODED_VISUAL_CHECK["+vr.failureClass+"]: "+vr.failedScenes.size()
                    +" failed scene(s) across parts "+vr.affectedParts+": "+summarizeFailures(vr.failedScenes));
            }
            progress.report("SAMPLE4_ENCODED_VERIFY_OK_"+vr.encodedPixelVerifiedScenes+"_OF_"+vr.totalScenesValidated
                +"_REUSED_"+vr.verifiedPartsReused+"_REGEN_"+vr.partsRegenerated+"_THERMAL_"+vr.thermalPauses);
        }finally{clock.delete();if(sound!=null)sound.delete();}
    }
    /** Check that joining did not accumulate per-part frame losses, duplicates or
     * durations. Audio/video duration and every scene's settled artwork/blank tail
     * are separately verified by the original Sample 4 checks. */
    private static void checkJoinedFrameClock(File output,long duration,Cancellation cancel)throws Exception{
        MediaExtractor extractor=new MediaExtractor();
        try{
            extractor.setDataSource(output.getAbsolutePath());
            int track=-1;
            for(int i=0;i<extractor.getTrackCount();i++){
                MediaFormat m=extractor.getTrackFormat(i);
                String mime=m.getString(MediaFormat.KEY_MIME);
                if(mime!=null&&mime.startsWith("video/")){
                    if(track!=-1)throw new IOException("Joined MP4 has multiple video tracks");
                    if(!m.containsKey(MediaFormat.KEY_DURATION)||Math.abs(m.getLong(MediaFormat.KEY_DURATION)-duration*1000L)>100_000)
                        throw new IOException("Joined video frame duration mismatch");
                    track=i;
                }
            }
            if(track<0)throw new IOException("Joined MP4 video track missing");
            extractor.selectTrack(track);long count=0,min=Long.MAX_VALUE,max=-1;
            while(extractor.getSampleTrackIndex()>=0){
                if((count&511)==0)LocalFinalVideoService.check(cancel);
                long pts=extractor.getSampleTime();min=Math.min(min,pts);max=Math.max(max,pts);count++;extractor.advance();
            }
            long expected=(duration*30+999)/1000;
            if(Math.abs(count-expected)>1||min<0||min>34_000||
                Math.abs(max-(expected-1)*1_000_000L/30)>100_000)
                throw new IOException("Joined MP4 frame clock mismatch: "+count+"/"+expected);
        }finally{extractor.release();}
    }
    private void exportInternal(List<File> clips,File voice,AudioInfo info,LocalFinalEditPlan plan,File output,Cancellation cancel,
                                Progress progress,List<String> scripts,TextureOverlay overlay,List<SoundEffectSynthesizer.SfxCue> cues)throws Exception{
        File parent=output.getParentFile();
        if(parent!=null){
            long required=LongVideoExportPlan.estimatedMp4Bytes(info.duration)+Math.round(info.duration*info.rate/1000.0)*2L*info.channels+48L*1024*1024;
            long avail=parent.getUsableSpace();
            if(avail>0&&avail<required){
                throw new IOException("Insufficient storage: need about "+((required+1048575)/1048576)+" MiB free; available "+(avail/1048576)+" MiB.");
            }
        }
        File sound=File.createTempFile("jarvis-sfx-",".wav",parent);
        File masterAudio=File.createTempFile("jarvis-master-",".wav",parent);
        File clock=null;
        try{
            MasterAudioVideoSync.MasterTimeline master=new MasterAudioVideoSync.MasterTimeline(plan.duration,0L);
            AudioInfo mixInfo=new AudioInfo(Math.max(info.duration,master.masterDurationMs),info.rate,info.channels);
            sfx(sound,plan,mixInfo,cancel,cues);
            mixMasterWithSceneMusic(voice,sound,masterAudio,mixInfo,master,plan,scripts,cancel);
            List<EditedMediaItem> items=new ArrayList<>();
            if(overlay instanceof Sample4ArtworkOverlay){
                // A single image clock yields a stable 30 fps timeline, independent of Flow cadence.
                clock=File.createTempFile("jarvis-clock-",".png",output.getParentFile());
                Bitmap blank=Bitmap.createBitmap(1920,1080,Bitmap.Config.ARGB_8888);
                try(FileOutputStream out=new FileOutputStream(clock)){
                    blank.eraseColor(Color.WHITE);
                    if(!blank.compress(Bitmap.CompressFormat.PNG,100,out))throw new IOException("Cannot create frame clock");
                }finally{blank.recycle();}
                MediaItem image=new MediaItem.Builder().setUri(Uri.fromFile(clock))
                    .setImageDurationMs(master.masterDurationMs).build();
                items.add(new EditedMediaItem.Builder(image).setFrameRate(30).build());
            }else for(int i=0;i<clips.size();i++){
                LocalFinalEditPlan.Scene scene=plan.scenes.get(i);
                List<Effect> effects=Arrays.asList(new SpeedChangeEffect(scene.speed()),
                    FrameDropEffect.createDefaultFrameDropEffect(30f),
                    Presentation.createForWidthAndHeight(1920,1080,Presentation.LAYOUT_SCALE_TO_FIT));
                items.add(new EditedMediaItem.Builder(MediaItem.fromUri(Uri.fromFile(clips.get(i))))
                    .setRemoveAudio(true).setDurationUs(scene.source*1000L)
                    .setEffects(new Effects(Collections.emptyList(),effects)).build());
            }
            MediaItem masterMedia=new MediaItem.Builder()
                .setUri(Uri.fromFile(masterAudio))
                .setClippingConfiguration(new MediaItem.ClippingConfiguration.Builder()
                    .setEndPositionMs(master.masterDurationMs).build())
                .build();
            EditedMediaItem masterAudioItem=new EditedMediaItem.Builder(masterMedia)
                .setRemoveVideo(true).setDurationUs(master.masterDurationUs).build();
            Composition composition=new Composition.Builder(new EditedMediaItemSequence.Builder(items).build(),
                new EditedMediaItemSequence.Builder(masterAudioItem).build())
                .setEffects(new Effects(Collections.emptyList(),Collections.singletonList(new OverlayEffect(
                    Collections.<TextureOverlay>singletonList(overlay))))).build();
            if(output.exists()&&!output.delete())throw new IOException("Cannot prepare export file");
            run(composition,output,plan.duration,cancel,progress);
            MasterAudioVideoSync.inspectAndAlignMp4Sync(output,master,parent);
            checkTracks(output,plan.duration);
            if(overlay instanceof Sample4ArtworkOverlay){
                Sample4EncodedVisualVerifier.VerificationReport vr=checkNativeVisuals(output,plan,scripts,timelines,cancel,progress,null,null,null,cues);
                lastEncodedVerificationReport=vr;
                if(!vr.finalMp4Verified){
                    throw new IOException("SAMPLE4_ENCODED_VISUAL_CHECK["+vr.failureClass+"]: "+vr.failedScenes.size()
                        +" failed scene(s) across parts "+vr.affectedParts+": "+summarizeFailures(vr.failedScenes));
                }
            }
        }finally{sound.delete();masterAudio.delete();if(clock!=null)clock.delete();}
    }
    private static boolean allScenesPassed(List<Sample4EncodedVisualVerifier.SceneVerificationResult> results){
        for(Sample4EncodedVisualVerifier.SceneVerificationResult sr:results){
            if(!sr.passed())return false;
        }
        return true;
    }
    private static String summarizeFailures(List<Sample4EncodedVisualVerifier.SceneVerificationResult> results){
        StringBuilder sb=new StringBuilder();
        for(Sample4EncodedVisualVerifier.SceneVerificationResult sr:results){
            if(sr.passed())continue;
            if(sb.length()>0)sb.append(" | ");
            sb.append("S").append(sr.sceneNumber).append(":").append(sr.status).append("(").append(sr.diagnostic).append(")");
        }
        return sb.length()>0?sb.toString():"NONE";
    }
    private String captureSystemicDiagnostics(
        File mp4,long globalOffsetMs,List<Sample4EncodedVisualVerifier.SceneVerificationResult> results,
        File diagDir,Progress progress
    ){
        try(AndroidDecodedFrameReader refReader=new AndroidDecodedFrameReader(mp4,globalOffsetMs,lastCalibratedColorMeta)){
            int exported=0;
            String refSummary="";
            boolean firstFailDone=false;
            for(Sample4EncodedVisualVerifier.SceneVerificationResult sr:results){
                boolean keyScene=(sr.sceneNumber==1||sr.sceneNumber==11||sr.sceneNumber==43);
                boolean isFirstFail=!firstFailDone&&!sr.passed();
                if(!keyScene&&!isFirstFail)continue;
                if(sr.samples.isEmpty())continue;
                Sample4EncodedVisualVerifier.FrameSampleResult sample=sr.samples.get(sr.samples.size()-1);
                if(isFirstFail){
                    firstFailDone=true;
                    Sample4EncodedVisualVerifier.FrameSampleResult ref=refReader.readIndependentBitmapReference(sample.requestedGlobalMs);
                    if(ref!=null&&ref.metrics!=null){
                        refSummary=" | mmrRefS"+sr.sceneNumber+"@"+sample.requestedGlobalMs+"ms white="
                            +String.format(Locale.ROOT,"%.2f",ref.metrics.whiteBgFraction)
                            +" fg="+String.format(Locale.ROOT,"%.4f",ref.metrics.foregroundFraction)
                            +" (ptsUnverified)";
                    }
                }
                if(exported<4&&diagDir!=null){
                    File png=new File(diagDir,"diag_S"+sr.sceneNumber+"_"+sample.requestedGlobalMs+"ms.png");
                    if(refReader.exportDiagnosticPng(png,sample.requestedGlobalMs,
                        "S"+sr.sceneNumber+"_"+sr.status,sample.metrics)){
                        exported++;
                    }
                }
            }
            if(exported>0&&progress!=null){
                progress.report("VERIFIER_DIAG_PNG_EXPORTED_"+exported);
            }
            return refSummary+(exported>0?" | diagPngs="+exported:"");
        }catch(Throwable ignored){
            return "";
        }
    }
    /** V1023: Verifies every scene's decoded frames inside one individual render part using calibrated color & exact PTS. */
    private List<Sample4EncodedVisualVerifier.SceneVerificationResult> verifyPartScenes(
        File partMp4,LongVideoExportPlan.Part part,LocalFinalEditPlan plan,List<String> scripts,
        Map<Integer,Sample4SourceTimeline> clocks,Cancellation cancel
    )throws Exception{
        List<Sample4EncodedVisualVerifier.SceneVerificationResult> results=new ArrayList<>();
        try(AndroidDecodedFrameReader reader=new AndroidDecodedFrameReader(partMp4,part.start,lastCalibratedColorMeta)){
            for(int i=0;i<plan.scenes.size();i++){
                LocalFinalEditPlan.Scene scene=plan.scenes.get(i);
                if(scene.end<=part.start||scene.start>=part.end)continue;
                LocalFinalVideoService.check(cancel);
                boolean isFinal=(i==plan.scenes.size()-1);
                Sample4MotionPlan.Page preResolved=lastResolvedPages.get(scene.number);
                Sample4MotionPlan.Page page=preResolved!=null?preResolved:Sample4MotionPlan.create(scene,scripts.get(i),
                    wordAlignments.get(scene.number),orderedWordAlignments.get(scene.number),isFinal);
                Sample4SourceTimeline clock=clocks.get(scene.number);
                long authEnd=Sample4PagePlan.authoritativeSpeechEnd(scene,page);
                Long resScroll=lastResolvedScrollStarts.get(scene.number);
                long scroll=resScroll!=null?resScroll:Sample4PagePlan.scrollStart(scene,isFinal,authEnd);
                Sample4AuthoritativeTimeline.SceneSchedule sched=loadedAuthTimeline.scene(scene.number);
                boolean headingSuppressed=loadedAuthTimeline.isHeadingSuppressed(scene.number);
                long[] persistedLabelAt=sched!=null?sched.sourceLabelAt:null;
                List<Long> planned=Sample4EncodedVisualVerifier.sampleTimestampsForScene(
                    scene,page,clock,scroll,headingSuppressed,persistedLabelAt);
                long firstSettled=planned.get(0);
                long introCheck=introCheckMs(scene,page,clock,scroll);
                planned=withIntroCheck(planned,introCheck);
                List<Long> inPart=new ArrayList<>();
                for(long t:planned){
                    if(t>=part.start&&t<part.end)inPart.add(t);
                }
                if(inPart.isEmpty())continue;
                List<Sample4EncodedVisualVerifier.FrameSampleResult> samples=
                    reader.readAndAnalyzeBatch(inPart,scene.start,scroll,cancel);
                results.add(Sample4EncodedVisualVerifier.requireIntroArtwork(
                    Sample4EncodedVisualVerifier.evaluateSceneSamples(
                        scene.number,part.number,firstSettled,scroll,samples),
                    inPart.contains(introCheck)?introCheck:-1L));
            }
        }
        return results;
    }
    private long introCheckMs(LocalFinalEditPlan.Scene scene,Sample4MotionPlan.Page page,
                              Sample4SourceTimeline clock,long scroll){
        if(!verifyIntroArtwork)return -1L;
        boolean hasArt=clock!=null;
        for(Sample4MotionPlan.Beat beat:page.beats)hasArt|=beat.icon!=null;
        long at=hasArt?Sample4IntroArtwork.earlyCheckMs(scene.start,scroll):-1L;
        return at<0L?-1L:Sample4PagePlan.frameAtOrAfter(at);
    }
    private static List<Long> withIntroCheck(List<Long> checks,long at){
        if(at<0L||checks.contains(at))return checks;
        TreeSet<Long> combined=new TreeSet<>(checks);
        combined.add(at);
        return new ArrayList<>(combined);
    }
    private static String computeFileSha256(File file){
        if(file==null||!file.isFile())return "";
        try{
            java.security.MessageDigest md=java.security.MessageDigest.getInstance("SHA-256");
            try(InputStream in=new FileInputStream(file)){
                byte[] buf=new byte[65536];
                int n;
                while((n=in.read(buf))!=-1)md.update(buf,0,n);
            }
            StringBuilder sb=new StringBuilder(64);
            for(byte b:md.digest())sb.append(String.format(Locale.US,"%02x",b&0xFF));
            return sb.toString();
        }catch(Throwable ignored){
            return "";
        }
    }
    /**
     * V1028: Persistent, batched, thermal-aware frame-accurate encoded pixel verification.
     * - Binds per-scene & per-sample checkpoints to MP4 SHA-256, size, authoritative timeline hash,
     *   verifier version, and decoder calibration identity.
     * - Reuses strictly verified scenes without re-decoding and prioritizes evidence-gap scenes
     *   (e.g., Parts 4 & 5) first in adaptive batches of 5–10 scenes.
     * - Opens a fresh AndroidDecodedFrameReader per batch and releases ALL codec/extractor/Image/buffer
     *   resources cleanly between batches with thermal cooling while zero decoders are held open.
     */
    private Sample4EncodedVisualVerifier.VerificationReport checkNativeVisuals(
        File output,LocalFinalEditPlan plan,List<String> scripts,Map<Integer,Sample4SourceTimeline> clocks,
        Cancellation cancel,Progress progress,List<LongVideoExportPlan.Part> parts,File checkpointFolder,
        List<File> artwork,List<SoundEffectSynthesizer.SfxCue> cues
    )throws Exception{
        int total=plan.scenes.size();
        List<String> notes=new ArrayList<>(lastVerificationNotes);
        File diagDir=checkpointFolder!=null&&checkpointFolder.getParentFile()!=null
            ? new File(checkpointFolder.getParentFile(),"verifier_diagnostics") : null;
        File ckptDir=diagDir!=null?new File(diagDir,"verifier_checkpoints")
            :(output!=null&&output.getParentFile()!=null?new File(output.getParentFile(),"verifier_checkpoints"):null);

        String mp4Sha=computeFileSha256(output);
        String timelineHash=Sample4VerificationCheckpointStore.buildTimelineHash(
            plan,loadedAuthTimeline,lastResolvedScrollStarts);
        String calIdentity=Sample4VerificationCheckpointStore.buildCalibrationIdentity(
            lastCalibratedColorMeta,lastCalibrationStatus);
        File ckptFile=Sample4VerificationCheckpointStore.checkpointFileFor(ckptDir,mp4Sha);
        Sample4VerificationCheckpointStore.Binding binding=new Sample4VerificationCheckpointStore.Binding(
            mp4Sha,output!=null?output.length():0L,timelineHash,
            Sample4EncodedVisualVerifier.VERIFIER_VERSION
                +(verifyIntroArtwork?"|"+Sample4IntroArtwork.POLICY:""),calIdentity,total);
        Sample4VerificationCheckpointStore store=Sample4VerificationCheckpointStore.loadOrCreate(ckptFile,binding);
        if(store.wasInvalidatedOnLoad()){
            notes.add("CHECKPOINT_RESET: "+store.getInvalidationReason());
        }

        // Precompute immutable per-scene verification schedule without opening any decoder.
        List<Integer> orderedNums=new ArrayList<>(total);
        Map<Integer,Integer> idxByScene=new HashMap<>(total);
        Map<Integer,Integer> sceneToPart=new HashMap<>(total);
        Map<Integer,Long> sceneToFirst=new HashMap<>(total);
        Map<Integer,Long> sceneToScroll=new HashMap<>(total);
        Map<Integer,Long> sceneToPlannedOnset=new HashMap<>(total);
        Map<Integer,List<Long>> sceneToChecks=new HashMap<>(total);
        Map<Integer,Long> sceneToIntroCheck=new HashMap<>(total);
        Map<Integer,Boolean> sceneIsFinal=new HashMap<>(total);
        Map<Integer,Boolean> sceneCleanCut=new HashMap<>(total);
        for(int i=0;i<total;i++){
            LocalFinalEditPlan.Scene scene=plan.scenes.get(i);
            boolean isFinal=(i==total-1);
            Sample4AuthoritativeTimeline.SceneSchedule sched=loadedAuthTimeline.scene(scene.number);
            boolean headingSuppressed=loadedAuthTimeline.isHeadingSuppressed(scene.number);
            long[] persistedLabelAt=sched!=null?sched.sourceLabelAt:null;
            long[] persistedRevStarts=sched!=null?sched.sourceRevealStarts():null;
            Sample4MotionPlan.Page preResolved=lastResolvedPages.get(scene.number);
            Sample4MotionPlan.Page page=preResolved!=null?preResolved:Sample4MotionPlan.create(scene,scripts.get(i),
                wordAlignments.get(scene.number),orderedWordAlignments.get(scene.number),isFinal);
            Sample4SourceTimeline clock=clocks.get(scene.number);
            long authEnd=sched!=null?sched.speechEndMs:Sample4PagePlan.authoritativeSpeechEnd(scene,page);
            Long resScroll=lastResolvedScrollStarts.get(scene.number);
            long scroll=resScroll!=null?resScroll:Sample4PagePlan.scrollStart(scene,isFinal,authEnd);
            boolean cleanCut=!isFinal&&scroll>=scene.end;
            int partNum=(parts!=null&&!parts.isEmpty())
                ? Sample4EncodedVisualVerifier.mapGlobalToPart(scene.start,parts).partNumber : 1;
            long plannedOnsetMs=Sample4PagePlan.firstVisualOnsetMs(
                scene,page,clock,scroll,headingSuppressed,persistedRevStarts,persistedLabelAt);
            List<Long> checks=Sample4EncodedVisualVerifier.sampleTimestampsForScene(
                scene,page,clock,scroll,headingSuppressed,persistedLabelAt);
            long first=checks.isEmpty()?scene.start:checks.get(0);
            long introCheck=introCheckMs(scene,page,clock,scroll);
            checks=withIntroCheck(checks,introCheck);
            sceneToIntroCheck.put(scene.number,introCheck);

            orderedNums.add(scene.number);
            idxByScene.put(scene.number,i);
            sceneToPart.put(scene.number,partNum);
            sceneToFirst.put(scene.number,first);
            sceneToScroll.put(scene.number,scroll);
            sceneToPlannedOnset.put(scene.number,plannedOnsetMs);
            sceneToChecks.put(scene.number,checks);
            sceneIsFinal.put(scene.number,isFinal);
            sceneCleanCut.put(scene.number,cleanCut);
        }

        boolean initialElevated=Sample4ThermalController.isElevated(thermalController.getLastThermalLevel())
            ||Sample4ThermalController.isSevereOrHigher(thermalController.getLastThermalLevel());
        int initialBatchSize=Sample4EncodedVisualVerifier.adaptiveBatchSize(initialElevated,false,0);
        Sample4VerificationCheckpointStore.BatchPlan batchPlan=store.planVerificationBatches(
            orderedNums,sceneToPart,sceneToFirst,sceneToScroll,initialBatchSize);
        notes.add("CHECKPOINT_PLAN: reused="+batchPlan.reusableSceneNumbers.size()
            +" priorityGaps="+batchPlan.priorityGapSceneNumbers.size()
            +" pending="+batchPlan.pendingSceneNumbers.size()
            +" batchSize="+initialBatchSize);
        if(progress!=null){
            progress.report("VERIFY_CKPT_REUSED_"+batchPlan.reusableSceneNumbers.size()
                +"_TODO_"+batchPlan.totalToVerify()+"_OF_"+total);
        }

        // Dynamic queue lets adaptive batch sizing shrink to 5 after thermal/recovery events or grow to 10 when clean.
        List<Integer> remainingQueue=new ArrayList<>(batchPlan.totalToVerify());
        remainingQueue.addAll(batchPlan.priorityGapSceneNumbers);
        remainingQueue.addAll(batchPlan.pendingSceneNumbers);
        int cursor=0;
        int batchIndex=0;
        int cleanBatchStreak=0;
        int currentBatchSize=initialBatchSize;
        boolean systemicHalted=false;
        String systemicFailClass=Sample4EncodedVisualVerifier.FAIL_CLASS_NONE;

        if(store.isOpeningFrameChecked()&&!store.getOpeningFrameNote().isEmpty()){
            notes.add(store.getOpeningFrameNote());
        }

        while(cursor<remainingQueue.size()&&!systemicHalted){
            LocalFinalVideoService.check(cancel);
            // Release all decoders BEFORE thermal cooling so hardware cools cleanly.
            thermalController.awaitSafeThermal(
                "VERIFY_BATCH_"+(batchIndex+1),
                ()->LocalFinalVideoService.check(cancel),
                progress!=null?progress::report:null
            );
            String tLevel=thermalController.getLastThermalLevel();
            boolean thermalHot=Sample4ThermalController.isElevated(tLevel)
                ||Sample4ThermalController.isSevereOrHigher(tLevel);
            if(thermalHot){
                currentBatchSize=Sample4VerificationCheckpointStore.MIN_BATCH_SIZE;
            }
            int end=Math.min(remainingQueue.size(),cursor+currentBatchSize);
            List<Integer> batchScenes=remainingQueue.subList(cursor,end);
            batchIndex++;
            boolean batchHadRecovery=false;
            String batchErr="";
            int batchSessions=0,batchRetries=0,batchFallbacks=0;

            if(progress!=null){
                progress.report("VERIFY_BATCH_"+batchIndex+"_REUSED_"+batchPlan.reusableSceneNumbers.size()
                    +"_VERIFIED_"+store.countStrictVerifiedScenes()+"_OF_"+total);
            }

            try(AndroidDecodedFrameReader reader=new AndroidDecodedFrameReader(output,0L,lastCalibratedColorMeta)){
                if(!store.isOpeningFrameChecked()){
                    LocalFinalVideoService.check(cancel);
                    Sample4EncodedVisualVerifier.FrameSampleResult openSample=
                        reader.readAndAnalyze(0L,0L,Math.max(1L,plan.duration),cancel);
                    String openNote="";
                    if(openSample.metrics!=null&&openSample.metrics.foregroundFraction>0.0025){
                        openNote="Opening frame 0ms not pure blank ("+openSample.metrics.summary()+")";
                        notes.add(openNote);
                    }
                    store.setOpeningFrameResult(true,openNote);
                }

                for(int sceneNum:batchScenes){
                    LocalFinalVideoService.check(cancel);
                    int i=idxByScene.get(sceneNum);
                    LocalFinalEditPlan.Scene scene=plan.scenes.get(i);
                    boolean isFinal=Boolean.TRUE.equals(sceneIsFinal.get(sceneNum));
                    boolean cleanCut=Boolean.TRUE.equals(sceneCleanCut.get(sceneNum));
                    int partNum=sceneToPart.get(sceneNum);
                    long first=sceneToFirst.get(sceneNum);
                    long scroll=sceneToScroll.get(sceneNum);
                    long plannedOnsetMs=sceneToPlannedOnset.get(sceneNum);
                    List<Long> checks=sceneToChecks.get(sceneNum);
                    boolean sceneAuth=loadedAuthTimeline.isSceneAuthoritative(sceneNum);

                    if(progress!=null){
                        progress.report("VERIFY_SCENE_"+sceneNum+"_OF_"+total
                            +"_CKPT_"+store.countStrictVerifiedScenes());
                    }

                    if(!isFinal&&!cleanCut){
                        long trans=scene.end-scroll;
                        long tailOffset=Math.min(25L,Math.max(10L,Math.min(90L,trans/5L)/2L));
                        long tail=Math.max(scene.start,scene.end-tailOffset);
                        Sample4EncodedVisualVerifier.FrameSampleResult tailSample=
                            reader.readAndAnalyze(tail,scene.start,scene.end,cancel);
                        if(tailSample.ptsAcceptable&&tailSample.metrics!=null
                            &&!tailSample.metrics.isGenuinelyBlank()
                            &&tailSample.metrics.foregroundFraction>0.0025){
                            notes.add("S"+sceneNum+": scroll tail residual ("+tailSample.metrics.summary()+")");
                        }
                    }

                    List<Sample4EncodedVisualVerifier.FrameSampleResult> samples=
                        reader.readAndAnalyzeBatch(checks,scene.start,scroll,cancel);
                    Sample4EncodedVisualVerifier.SceneVerificationResult preliminary=
                        Sample4EncodedVisualVerifier.evaluateSceneSamples(sceneNum,partNum,first,scroll,samples);
                    Sample4EncodedVisualVerifier.SceneVerificationResult res;
                    if(!preliminary.passed()
                        &&!Sample4EncodedVisualVerifier.FAIL_CLASS_PLANE_LAYOUT.equals(preliminary.failureClass)
                        &&!Sample4EncodedVisualVerifier.STATUS_FAIL_CORRUPT_BG.equals(preliminary.status)){
                        List<Long> probeTimes=Sample4EncodedVisualVerifier.onsetProbeTimestampsForScene(
                            scene.start,scene.start,scroll,10);
                        List<Long> probeToRun=new ArrayList<>(probeTimes.size());
                        for(long pt:probeTimes){
                            if(!checks.contains(pt))probeToRun.add(pt);
                        }
                        List<Sample4EncodedVisualVerifier.FrameSampleResult> probeSamples=
                            probeToRun.isEmpty()?Collections.emptyList()
                                :reader.readAndAnalyzeBatch(probeToRun,scene.start,scroll,cancel);
                        res=Sample4EncodedVisualVerifier.evaluateSceneWithOnsetAnalysis(
                            sceneNum,partNum,first,plannedOnsetMs,scroll,samples,probeSamples,sceneAuth);
                    }else{
                        res=Sample4EncodedVisualVerifier.evaluateSceneWithOnsetAnalysis(
                            sceneNum,partNum,first,plannedOnsetMs,scroll,samples,Collections.emptyList(),sceneAuth);
                    }

                    res=Sample4EncodedVisualVerifier.requireIntroArtwork(res,sceneToIntroCheck.get(sceneNum));
                    store.putScene(res);
                    if(!res.pixelVerified||!res.passed()){
                        for(Sample4EncodedVisualVerifier.FrameSampleResult fsr:res.samples){
                            if(!fsr.ptsVerified||!fsr.colorCalibrated||!fsr.decoded||fsr.attemptNumber>1){
                                notes.add("DIAG: "+Sample4EncodedVisualVerifier.formatSampleDiagnostic(
                                    sceneNum,fsr.requestedGlobalMs,fsr.actualGlobalPtsMs,
                                    fsr.decoderName,fsr.attemptNumber,fsr.errorDetail,
                                    lastCalibrationStatus,res.pixelVerified?"":res.evidenceGapReason(),
                                    store.countStrictVerifiedScenes(),total));
                                break;
                            }
                        }
                        if(!res.passed()){
                            batchHadRecovery=true;
                            // Check systemic circuit-breaker across all scenes currently stored.
                            List<Sample4EncodedVisualVerifier.SceneVerificationResult> snapshot=new ArrayList<>();
                            for(int sn:orderedNums){
                                Sample4EncodedVisualVerifier.SceneVerificationResult curSr=store.getScene(sn);
                                if(curSr!=null)snapshot.add(curSr);
                            }
                            Sample4EncodedVisualVerifier.SystemicFailureDiagnosis sys=
                                Sample4EncodedVisualVerifier.detectSystemicVerifierFailure(snapshot);
                            if(sys.isSystemic){
                                systemicHalted=true;
                                systemicFailClass=sys.failureClass;
                                notes.add("SYSTEMIC_HALT: "+sys.reason);
                                break;
                            }
                        }
                    }
                    if(reader.getRetryCount()>0){
                        batchHadRecovery=true;
                        batchErr=reader.getLastErrorDetail();
                        // Persist immediately after recovery so partial progress survives any crash.
                        try{store.save();}catch(IOException ignored){}
                    }
                }
                batchSessions=reader.getDecoderSessionCount();
                batchRetries=reader.getRetryCount();
                batchFallbacks=reader.getFallbackSampleCount();
                if(!reader.getLastErrorDetail().isEmpty())batchErr=reader.getLastErrorDetail();
            }
            // Reader (MediaCodec, MediaExtractor, Images, scratch buffers, retriever) is now 100% released.
            store.recordBatchMetrics(batchSessions,batchRetries,batchFallbacks,batchErr);
            try{
                store.save();
            }catch(IOException saveErr){
                notes.add("CHECKPOINT_SAVE_WARN: "+saveErr.getMessage());
            }
            if(batchHadRecovery||batchRetries>0||batchFallbacks>0){
                cleanBatchStreak=0;
            }else{
                cleanBatchStreak++;
            }
            currentBatchSize=Sample4EncodedVisualVerifier.adaptiveBatchSize(
                thermalHot,batchHadRecovery||batchRetries>0||batchFallbacks>0,cleanBatchStreak);
            cursor=end;
        }

        // Reassemble ordered results across ALL scenes (reused strict checkpoints + newly verified scenes).
        int pixelVerified=0;
        int unresolved=0;
        int reqTotal=0,decTotal=0,exactPtsTotal=0,accPtsTotal=0,calTotal=0,visTotal=0,failTotal=0;
        List<Sample4EncodedVisualVerifier.SceneVerificationResult> allResults=new ArrayList<>(total);
        List<Sample4EncodedVisualVerifier.SceneVerificationResult> failedScenes=new ArrayList<>();
        List<Sample4EncodedVisualVerifier.SceneVerificationResult> evidenceGapScenes=new ArrayList<>();
        for(int sn:orderedNums){
            Sample4EncodedVisualVerifier.SceneVerificationResult res=store.getScene(sn);
            if(res==null)continue;
            allResults.add(res);
            reqTotal+=res.requestedSamples;
            decTotal+=res.decodedSamples;
            exactPtsTotal+=res.exactPtsConfirmedSamples;
            accPtsTotal+=res.acceptedPtsSamples;
            calTotal+=res.colorCalibratedSamples;
            visTotal+=res.visibleContentSamples;
            failTotal+=res.failedSamples;
            if(res.pixelVerified&&res.hasCompleteStrictSamples()){
                pixelVerified++;
            }else if(res.passed()){
                evidenceGapScenes.add(res);
                notes.add("EVIDENCE_GAP: "+res.evidenceGapReason());
            }
            if(!res.passed()){
                unresolved++;
                failedScenes.add(res);
                notes.add("S"+sn+" (P"+res.partNumber+") ["+res.status+"/"+res.failureClass+"] "+res.diagnostic);
            }else if(Sample4EncodedVisualVerifier.STATUS_PASS_EDGE_TRANSIENT.equals(res.status)){
                notes.add("S"+sn+" [PASS_EDGE_TRANSIENT] "+res.diagnostic);
            }
        }
        if(!failedScenes.isEmpty()){
            String refNote=captureSystemicDiagnostics(output,0L,failedScenes,diagDir,progress);
            if(!refNote.isEmpty())notes.add(refNote);
        }
        List<Integer> affectedParts=Sample4EncodedVisualVerifier.computeAffectedParts(failedScenes);
        String topFailClass=Sample4EncodedVisualVerifier.FAIL_CLASS_NONE;
        if(systemicHalted){
            topFailClass=systemicFailClass;
        }else if(!failedScenes.isEmpty()){
            topFailClass=failedScenes.get(0).failureClass;
            for(Sample4EncodedVisualVerifier.SceneVerificationResult fs:failedScenes){
                if(Sample4EncodedVisualVerifier.isGenuineContentFailure(fs.failureClass)){
                    topFailClass=fs.failureClass;
                    break;
                }
            }
        }else if(!evidenceGapScenes.isEmpty()){
            topFailClass=Sample4EncodedVisualVerifier.FAIL_CLASS_EVIDENCE_INCOMPLETE;
            TreeSet<Integer> gapParts=new TreeSet<>(affectedParts);
            for(Sample4EncodedVisualVerifier.SceneVerificationResult gs:evidenceGapScenes){
                if(gs.partNumber>0)gapParts.add(gs.partNumber);
            }
            affectedParts=new ArrayList<>(gapParts);
        }else if(!lastCalibrationPassed){
            topFailClass=Sample4EncodedVisualVerifier.FAIL_CLASS_DECODER_CALIBRATION;
        }
        boolean fullyVerified=(unresolved==0&&total>0&&allResults.size()==total
            &&pixelVerified==total&&evidenceGapScenes.isEmpty()&&lastCalibrationPassed&&!systemicHalted);
        String basis=fullyVerified
            ? Sample4QualityReport.TIMING_BASIS_ENCODED_PIXEL
            : Sample4QualityReport.TIMING_BASIS_RENDERED;
        return new Sample4EncodedVisualVerifier.VerificationReport(
            Sample4EncodedVisualVerifier.VERIFIER_VERSION,basis,allResults.size(),pixelVerified,
            lastPartsReused,lastPartsRegenerated,lastRecoveredScenes.size(),
            thermalController.getPauseCount(),unresolved,fullyVerified,
            lastCalibrationStatus,lastCalibratedColorMeta.rangeBasis,
            topFailClass,systemicHalted,
            reqTotal,decTotal,exactPtsTotal,accPtsTotal,calTotal,visTotal,failTotal,notes,
            failedScenes,affectedParts,loadedAuthTimeline.source,evidenceGapScenes,
            store.toSummaryJson()
        );
    }
    private static void checkTracks(File f,long duration)throws IOException{
        MediaExtractor x=new MediaExtractor();
        long audioDurationMs=-1L,videoDurationMs=-1L;
        long toleranceMs=Math.max(650L,Math.min(1200L,duration/100L));
        try{
            x.setDataSource(f.getAbsolutePath());
            for(int i=0;i<x.getTrackCount();i++){
                MediaFormat m=x.getTrackFormat(i);String mime=m.getString(MediaFormat.KEY_MIME);
                if(mime==null||(!mime.startsWith("audio/")&&!mime.startsWith("video/")))continue;
                if(!m.containsKey(MediaFormat.KEY_DURATION))
                    throw new IOException("Exported "+mime+" track duration missing");
                long trackMs=m.getLong(MediaFormat.KEY_DURATION)/1000L;
                if(Math.abs(trackMs-duration)>toleranceMs)
                    throw new IOException("Exported "+mime+" track duration mismatch ("+trackMs+"ms vs "+duration+"ms)");
                if(mime.startsWith("audio/")){
                    audioDurationMs=trackMs;
                }else{
                    videoDurationMs=trackMs;
                    int w=m.containsKey(MediaFormat.KEY_WIDTH)?m.getInteger(MediaFormat.KEY_WIDTH):0;
                    int h=m.containsKey(MediaFormat.KEY_HEIGHT)?m.getInteger(MediaFormat.KEY_HEIGHT):0;
                    if(w>0&&h>0&&!Sample4StyleProfile.isAspectRatio16By9(w,h))
                        throw new IOException("Exported video aspect ratio is not 16:9 ("+w+"x"+h+")");
                }
            }
            if(audioDurationMs<0L||videoDurationMs<0L)
                throw new IOException("Missing final audio or video track");
            long avDriftMs=Math.abs(videoDurationMs-audioDurationMs);
            if(avDriftMs>Sample4StyleProfile.MAX_AV_SYNC_DRIFT_MS)
                throw new IOException("A/V sync drift exceeded ("+avDriftMs+"ms; audio="+audioDurationMs+"ms, video="+videoDurationMs+"ms)");
        }finally{x.release();}
    }
    /** Actual measured per-track encoded duration & drift (strictly honest, never fabricated). */
    static final class TrackTiming {
        final long audioMs;
        final long videoMs;
        final long driftMs;
        TrackTiming(long audioMs,long videoMs){
            this.audioMs=audioMs;
            this.videoMs=videoMs;
            this.driftMs=(audioMs>=0L&&videoMs>=0L)?Math.abs(videoMs-audioMs):-1L;
        }
    }
    static TrackTiming measureTrackTiming(File mp4){
        if(mp4==null||!mp4.isFile()||mp4.length()==0L)return new TrackTiming(-1L,-1L);
        MediaExtractor x=new MediaExtractor();
        try{
            x.setDataSource(mp4.getAbsolutePath());
            long audioMs=-1L,videoMs=-1L;
            for(int i=0;i<x.getTrackCount();i++){
                MediaFormat m=x.getTrackFormat(i);
                String mime=m.getString(MediaFormat.KEY_MIME);
                if(mime==null||!m.containsKey(MediaFormat.KEY_DURATION))continue;
                long ms=Math.round(m.getLong(MediaFormat.KEY_DURATION)/1000.0);
                if(mime.startsWith("audio/"))audioMs=ms;
                else if(mime.startsWith("video/"))videoMs=ms;
            }
            return new TrackTiming(audioMs,videoMs);
        }catch(Exception ignored){
            return new TrackTiming(-1L,-1L);
        }finally{x.release();}
    }
    /** Measures actual encoded audio vs video track duration delta in ms (-1 if unavailable). */
    static long measureAvDriftMs(File mp4){
        return measureTrackTiming(mp4).driftMs;
    }
    /** Shared 15% Sample 4 SFX WAV builder used identically by both Preview and Final render. */
    static void writeSfxWav(File outWav,LocalFinalEditPlan plan,AudioInfo info,Cancellation cancel,List<SoundEffectSynthesizer.SfxCue> cues)throws Exception{
        sfx(outWav,plan,info,cancel,cues);
    }
    private void run(Composition composition,File output,long duration,Cancellation cancel,Progress progress)throws Exception{
        int bitrate=(int)Math.max(850000,Math.min(8000000,230L*1024*1024*8*1000/Math.max(1,duration)-220000));
        run(composition,output,duration,cancel,progress,bitrate,false);
    }
    private void run(Composition composition,File output,long duration,Cancellation cancel,Progress progress,int bitrate,boolean longJoin)throws Exception{
        HandlerThread thread=new HandlerThread("jarvis-local-editor");thread.start();
        Handler handler=new Handler(thread.getLooper());CountDownLatch done=new CountDownLatch(1);
        AtomicReference<Transformer> active=new AtomicReference<>();AtomicReference<Throwable> err=new AtomicReference<>();
        Runnable stop=()->{try{Transformer t=active.getAndSet(null);if(t!=null)t.cancel();}
            catch(RuntimeException e){err.compareAndSet(null,e);}finally{done.countDown();}};
        handler.post(()->{
            try{
                if(cancel.cancelled()){done.countDown();return;}
                DefaultEncoderFactory factory=new DefaultEncoderFactory.Builder(ctx)
                    .setRequestedVideoEncoderSettings(new VideoEncoderSettings.Builder().setBitrate(bitrate).build())
                    .setEnableFallback(true).build();
                Transformer t=new Transformer.Builder(ctx).setLooper(thread.getLooper()).setEncoderFactory(factory)
                    .setAudioMimeType(MimeTypes.AUDIO_AAC).setVideoMimeType(MimeTypes.VIDEO_H264)
                    .addListener(new Transformer.Listener(){
                        @Override public void onCompleted(Composition c,ExportResult r){active.set(null);done.countDown();}
                        @Override public void onError(Composition c,ExportResult r,ExportException e){err.set(e);active.set(null);done.countDown();}
                    }).build();
                active.set(t);t.start(composition,output.getAbsolutePath());
                handler.post(new Runnable(){int last=-1;@Override public void run(){
                    if(done.getCount()==0||active.get()!=t)return;
                    try{ProgressHolder holder=new ProgressHolder();if(t.getProgress(holder)==Transformer.PROGRESS_STATE_AVAILABLE&&last!=holder.progress){
                        last=holder.progress;progress.report("EDITING_1080P_"+last+"_PERCENT");}}catch(RuntimeException ignored){}
                    handler.postDelayed(this,750);
                }});
            }catch(RuntimeException|LinkageError e){err.set(e);stop.run();}
        });
        try{
            long deadline=SystemClock.elapsedRealtime()+Math.max(180000L,Math.min(longJoin?5400000L:1800000L,duration*8+120000));
            while(!done.await(500,TimeUnit.MILLISECONDS)){
                if(cancel.cancelled()){handler.post(stop);break;}
                if(SystemClock.elapsedRealtime()>=deadline){err.compareAndSet(null,new IOException("Editor timed out"));handler.post(stop);break;}
            }
            if(done.getCount()!=0&&!done.await(20,TimeUnit.SECONDS))throw new IOException("Editor cancellation timed out");
            LocalFinalVideoService.check(cancel);
            if(err.get()!=null)throw new IOException("Local encoding: "+err.get().getMessage(),err.get());
            if(!output.isFile()||output.length()==0)throw new IOException("No MP4 written");
        }catch(InterruptedException e){
            handler.post(stop);try{done.await(20,TimeUnit.SECONDS);}catch(InterruptedException ignored){}throw e;
        }finally{handler.removeCallbacksAndMessages(null);thread.quitSafely();}
    }
    /** Android text shaping preserves Hindi Unicode, not generative text. */
    private static final class Captions extends BitmapOverlay{
        final LocalFinalEditPlan p;Bitmap b;LocalFinalEditPlan.Cue previous;
        Captions(LocalFinalEditPlan p){this.p=p;}
        @Override public Bitmap getBitmap(long timeUs){
            LocalFinalEditPlan.Cue cue=p.cueAt(timeUs/1000L);
            if(b!=null&&cue==previous)return b;
            if(b==null)b=Bitmap.createBitmap(1920,1080,Bitmap.Config.ARGB_8888);
            b.eraseColor(Color.TRANSPARENT);previous=cue;if(cue==null)return b;
            Canvas canvas=new Canvas(b);TextPaint paint=new TextPaint(Paint.ANTI_ALIAS_FLAG);
            paint.setTypeface(Typeface.create("sans-serif",Typeface.BOLD));paint.setColor(Color.WHITE);
            StaticLayout layout=null;
            for(int size=54;size>=26;size-=4){
                paint.setTextSize(size);layout=StaticLayout.Builder.obtain(cue.text,0,cue.text.length(),paint,1640)
                    .setAlignment(Layout.Alignment.ALIGN_CENTER).setIncludePad(true).build();
                if(layout.getLineCount()<=2)break;
            }
            float bottom=1028,top=bottom-layout.getHeight()-28;
            Paint bg=new Paint(Paint.ANTI_ALIAS_FLAG);bg.setColor(0xd9172030);
            canvas.drawRoundRect(108,top,1812,bottom,22,22,bg);
            canvas.save();canvas.translate(140,top+14);layout.draw(canvas);canvas.restore();return b;
        }
        @Override public void release()throws VideoFrameProcessingException{
            try{super.release();}finally{if(b!=null){b.recycle();b=null;}}
        }
    }
    /**
     * Builds the Sample 4 SFX-only WAV track (zero background music) at exact 15% volume using
     * SOFT_POP, CLICK, WHOOSH, and SWIPE cues aligned to progressive reveals and scene transitions.
     */
    private static void sfx(File f,LocalFinalEditPlan p,AudioInfo a,Cancellation cancel,List<SoundEffectSynthesizer.SfxCue> cues)throws Exception{
        long count=Math.round(a.duration*a.rate/1000.0),bytes=count*2L*a.channels;
        if(bytes>Integer.MAX_VALUE-44)throw new IOException("SFX timeline too long");
        float[] popWave=SoundEffectSynthesizer.synthesize(Sample4StyleProfile.SfxType.SOFT_POP,a.rate);
        float[] clickWave=SoundEffectSynthesizer.synthesize(Sample4StyleProfile.SfxType.CLICK,a.rate);
        float[] whooshWave=SoundEffectSynthesizer.synthesize(Sample4StyleProfile.SfxType.WHOOSH,a.rate);
        float[] swipeWave=SoundEffectSynthesizer.synthesize(Sample4StyleProfile.SfxType.SWIPE,a.rate);
        final class ActiveCue {
            final long start,end;final float[] wave;final float gain;
            ActiveCue(long s,float[] w,float g){start=s;wave=w;gain=g;end=s+w.length;}
        }
        List<ActiveCue> timeline=new ArrayList<>(cues.size());
        for(SoundEffectSynthesizer.SfxCue cue:cues){
            if(cue==null)continue;
            float[] wave;
            switch(cue.type){
                case CLICK:wave=clickWave;break;
                case WHOOSH:wave=whooshWave;break;
                case SWIPE:wave=swipeWave;break;
                case SOFT_POP:default:wave=popWave;break;
            }
            long startSample=Math.max(0L,Math.round(cue.timestampMs*a.rate/1000.0));
            if(startSample<count)timeline.add(new ActiveCue(startSample,wave,cue.volumeRatio));
        }
        try(OutputStream o=new BufferedOutputStream(new FileOutputStream(f),65536)){
            o.write(new byte[]{'R','I','F','F'});le32(o,(int)(36+bytes));o.write(new byte[]{'W','A','V','E','f','m','t',' '});
            le32(o,16);le16(o,1);le16(o,a.channels);le32(o,a.rate);le32(o,a.rate*2*a.channels);le16(o,2*a.channels);le16(o,16);
            o.write(new byte[]{'d','a','t','a'});le32(o,(int)bytes);
            int firstActive=0,at=0;byte[] block=new byte[16384],zeros=new byte[65536];
            for(long n=0;n<count;n++){
                if((n&8191)==0)LocalFinalVideoService.check(cancel);
                while(firstActive<timeline.size()&&timeline.get(firstActive).end<=n)firstActive++;
                long next=firstActive==timeline.size()?count:Math.min(count,timeline.get(firstActive).start);
                if(next>n){
                    // Render the identical silent PCM samples in blocks rather
                    // than spending millions of loop iterations on quiet gaps.
                    if(at>0){o.write(block,0,at);at=0;}
                    long left=(next-n)*2L*a.channels;
                    while(left>0){
                        LocalFinalVideoService.check(cancel);
                        int size=(int)Math.min(left,zeros.length);o.write(zeros,0,size);left-=size;
                    }
                    n=next-1;continue;
                }
                float sample=0f;
                for(int k=firstActive;k<timeline.size();k++){
                    ActiveCue ac=timeline.get(k);
                    if(ac.start>n)break;
                    if(n<ac.end)sample+=ac.wave[(int)(n-ac.start)]*ac.gain;
                }
                if(sample>0.98f)sample=0.98f+(float)Math.tanh((sample-0.98f)*2f)*0.02f;
                else if(sample<-0.98f)sample=-0.98f+(float)Math.tanh((sample+0.98f)*2f)*0.02f;
                int v=Math.round(Math.max(-1f,Math.min(1f,sample))*32767f);
                for(int ch=0;ch<a.channels;ch++){block[at++]=(byte)v;block[at++]=(byte)(v>>8);if(at==block.length){o.write(block);at=0;}}
            }
            if(at>0)o.write(block,0,at);
        }
    }
    private static void le16(OutputStream o,int x)throws IOException{o.write(x&255);o.write(x>>>8&255);}
    private static void le32(OutputStream o,int x)throws IOException{le16(o,x);le16(o,x>>>16);}
}





