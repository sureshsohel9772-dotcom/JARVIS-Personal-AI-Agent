package com.jarvis.ai;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.json.*;

/** Verified, resumable automatic final export. Never changes the input script, clips or voice file. */
final class LocalFinalVideoService {
    static final String SOURCE="jarvis_local_editor";
    static final String NATIVE_ROUTE="META_IMAGES_DIRECT_V1";
    interface Cancellation {boolean cancelled();}
    interface Progress {void report(String value);}
    static final class AudioInfo {
        final long duration;final int rate,channels;
        AudioInfo(long d,int r,int c){duration=d;rate=r;channels=c;}
    }
    interface Exporter {
        AudioInfo inspect(File audio)throws IOException;
        default boolean usesSample4Pages(){return false;}
        default Sample4NarrationClock narrationClock(File voice,AudioInfo info,Cancellation cancel)throws Exception{return null;}
        default List<Integer> artworkFallbackScenes(){return Collections.emptyList();}
        default Set<Integer> adaptiveArtworkScenes(){return Collections.emptySet();}
        default Map<Integer,String> artworkOcrWarnings(){return Collections.emptyMap();}
        default Map<Integer,Sample4SourceTimeline> sourceTimelines(){return Collections.emptyMap();}
        default List<Sample4ImageNormalizer.NormalizationMeta> imageNormalizations(){return Collections.emptyList();}
        default Map<Integer,Sample4EmbeddedTextHandler.HandlingResult> embeddedTextResults(){return Collections.emptyMap();}
        default Sample4QualityReport qualityReport(){return null;}
        default long peakHeapMb(){return 0L;}
        default long measuredAvDriftMs(){return -1L;}
        default long audioDurationMs(){return -1L;}
        default long videoDurationMs(){return -1L;}
        default long rawPreTrimDriftMs(){return -1L;}
        default int aacTrimmedPackets(){return 0;}
        default int encoderDelaySamples(){return 0;}
        default int encoderPaddingSamples(){return 0;}
        default void setWordAlignments(Map<Integer,Map<String,Sample4WordSyncPlan.AlignedSpan>> alignments){}
        default void setOrderedWordAlignments(Map<Integer,List<Sample4WordAlignmentStore.AlignedWordEntry>> ordered){}
        default void setAlignmentMetadata(String modelId,boolean cacheHit,double avgConfidence,double exactRatio){}
        default void setAlignmentMetadata(String modelId,boolean cacheHit,String validationReason,String fingerprint,double avgConfidence,double exactRatio){
            setAlignmentMetadata(modelId,cacheHit,avgConfidence,exactRatio);
        }
        default void exportArtwork(List<File> clips,List<File> artwork,List<String> scripts,File audio,AudioInfo info,
                                   LocalFinalEditPlan plan,File output,Cancellation cancel,Progress progress)throws Exception {
            throw new IOException("Native Sample 4 pages unavailable");
        }
        default void exportArtworkCheckpointed(List<File> clips,List<File> artwork,List<String> scripts,File audio,AudioInfo info,
                                   LocalFinalEditPlan plan,File output,File checkpoints,Cancellation cancel,Progress progress)throws Exception {
            exportArtwork(clips,artwork,scripts,audio,info,plan,output,cancel,progress);
        }
        default void exportArtworkCheckpointed(List<File> clips,List<File> artwork,List<String> scripts,File audio,AudioInfo info,
                                   LocalFinalEditPlan plan,File output,File checkpoints,File normalizedDir,Cancellation cancel,Progress progress)throws Exception {
            exportArtworkCheckpointed(clips,artwork,scripts,audio,info,plan,output,checkpoints,cancel,progress);
        }
        // Optional for production exporter; legacy/test exporters retain the old audio path.
        default boolean supportsSceneBackgroundMusic(){return false;}
        default boolean supportsSceneIntroArtwork(){return false;}
        default void setSceneBackgroundMusicEnabled(boolean enabled){}
        default JSONObject sceneBackgroundMusicReport(){return null;}
        default int verifiedRenderParts(){return 0;}
        default void setAuthoritativeTimeline(Sample4AuthoritativeTimeline.LoadedTimeline timeline){}
        default JSONObject authoritativeTimelineJson(){return null;}
        default Sample4EncodedVisualVerifier.VerificationReport reverifyExistingMp4(
            File mp4,File voice,AudioInfo info,LocalFinalEditPlan plan,List<String> scripts,
            File diagnosticsDir,Cancellation cancel,Progress progress
        )throws Exception {
            throw new IOException("Re-verification of existing MP4 unavailable");
        }
        default Sample4EncodedVisualVerifier.VerificationReport repairAffectedParts(
            File existingMp4,List<File> artwork,List<String> scripts,File voice,AudioInfo info,
            LocalFinalEditPlan plan,List<Integer> affectedParts,File output,File checkpoints,
            File normalizedDir,Cancellation cancel,Progress progress
        )throws Exception {
            throw new IOException("Selective render-part recovery unavailable");
        }
        void export(List<File> clips,File audio,AudioInfo info,LocalFinalEditPlan plan,File output,Cancellation cancel,Progress progress)throws Exception;
    }
    private final ProjectRepository repo; private final ArtifactVerifier verifier;private final Exporter exporter;private final File cache;
    LocalFinalVideoService(ProjectRepository r,ArtifactVerifier v,Exporter e,File c){repo=r;verifier=v;exporter=e;cache=c;}
    static void check(Cancellation c)throws InterruptedException{
        if(c.cancelled()||Thread.currentThread().isInterrupted())throw new InterruptedException("Editing interrupted");
    }
    static String signature(ProjectRepository.YouTubeProject p,JSONArray clips){
        if(clips==null)return "";
        StringBuilder b=new StringBuilder("local-editor-v1|").append(p.scriptSha256).append('|').append(p.voiceOverSha256);
        for(int i=0;i<clips.length();i++){JSONObject c=clips.optJSONObject(i);if(c==null)return "";b.append('|').append(c.optInt("sceneNumber")).append(':').append(c.optString("sha256"));}
        return ProjectRepository.computeSha256Hex(b.toString().getBytes(StandardCharsets.UTF_8));
    }
    static String artworkSignature(ProjectRepository.YouTubeProject p,JSONArray clips,JSONArray images){
        return artworkSignature(p,clips,images,Sample4PagePlan.MODE);
    }
    private static String artworkSignature(ProjectRepository.YouTubeProject p,JSONArray clips,JSONArray images,String mode){
        if(images==null||clips==null||images.length()!=clips.length())return "";
        StringBuilder b=new StringBuilder(mode).append('|').append(signature(p,clips));
        for(int i=0;i<images.length();i++){
            JSONObject image=images.optJSONObject(i);
            if(image==null||image.optInt("sceneNumber")!=i+1||image.optString("sha256").length()!=64)return "";
            b.append('|').append(image.optString("sha256"));
        }
        return ProjectRepository.computeSha256Hex(b.toString().getBytes(StandardCharsets.UTF_8));
    }
    static String outputSignature(ProjectRepository.YouTubeProject p,JSONObject art,JSONObject meta){
        if(NATIVE_ROUTE.equals(meta.optString("inputRoute")))
            return nativeSignature(p,art,meta.optString("renderMode"));
        return Sample4PagePlan.isNativeMode(meta.optString("renderMode"))?
            artworkSignature(p,art.optJSONArray("generatedClips"),art.optJSONArray("generatedImages"),meta.optString("renderMode")):
            signature(p,art.optJSONArray("generatedClips"));
    }
    /** Binds native exports to ordered verified image identities, the exact
     * scene script, and original audio; legacy clip metadata is deliberately irrelevant. */
    static String nativeSignature(ProjectRepository.YouTubeProject p,JSONObject art,String mode){
        if(p==null||art==null||!Sample4PagePlan.isNativeMode(mode))return "";
        JSONArray images=art.optJSONArray("generatedImages"),rows=art.optJSONArray("scenes");
        int n=art.optInt("sceneCount");
        if(n<1||images==null||rows==null||images.length()!=n||rows.length()!=n)return "";
        StringBuilder combined=new StringBuilder(),key=new StringBuilder(NATIVE_ROUTE).append('|').append(mode)
            .append('|').append(p.scriptSha256).append('|').append(p.voiceOverSha256);
        if(Sample4PagePlan.MODE.equals(mode)){
            key.append('|').append(Sample4Typography.checkpointFingerprint());
        }else if("SAMPLE4_NATIVE_SKETCH_V16".equals(mode)){
            key.append('|').append("SAMPLE_3D_POPPINS_BOLD_V1|font=poppins_bold:700|primary=15365B|highlight=008EAF|maxWords=5|boxes=0|shadows=0|gradients=0|wordScroll=L2R_V1");
        }
        for(int i=0;i<n;i++){
            JSONObject image=images.optJSONObject(i),row=rows.optJSONObject(i);
            if(image==null||row==null||image.optInt("sceneNumber")!=i+1||row.optInt("sceneNumber")!=i+1)return "";
            String sha=image.optString("sha256"),script=row.optString("scriptExcerpt");
            if(!sha.matches("[0-9a-fA-F]{64}")||LocalFinalEditPlan.normalize(script).isEmpty())return "";
            if(i>0)combined.append(' ');
            combined.append(script);
            key.append('|').append(i+1).append(':').append(sha).append(':')
                .append(ProjectRepository.computeSha256Hex(script.getBytes(StandardCharsets.UTF_8)));
        }
        if(!LocalFinalEditPlan.normalize(combined.toString()).equals(LocalFinalEditPlan.normalize(p.originalScript)))return "";
        return ProjectRepository.computeSha256Hex(key.toString().getBytes(StandardCharsets.UTF_8));
    }
    private List<File> verifiedArtwork(String id,JSONObject art,Cancellation cancel)throws Exception{
        List<File> result=new ArrayList<>();JSONArray images=art.optJSONArray("generatedImages");
        for(int i=0;i<images.length();i++){
            check(cancel);JSONObject row=images.getJSONObject(i);
            File f=repo.resolveArtifactFile(id,row.optString("relativePath"));
            if(!verifier.verifyImageFile(f,row.optString("sha256")).verified)throw new IOException("Scene "+(i+1)+" artwork not verified");
            result.add(f);
        }
        return result;
    }
    int prepareNativeInputs(String id,Cancellation cancel)throws Exception{
        check(cancel);
        ProjectRepository.ProjectResult p=repo.loadProject(id);
        if(!p.ok||p.project==null||!repo.verifyProjectAudio(id).verified)throw new IOException("Original voice-over not verified");
        JSONObject art=repo.loadWorkflowArtifacts(id);
        String sig=nativeSignature(p.project,art,Sample4PagePlan.MODE);
        if(sig.isEmpty())throw new IOException("All ordered images and exact scene scripts required");
        int n=verifiedArtwork(id,art,cancel).size();
        check(cancel);
        if(!repo.updateWorkflowArtifacts(id,data->{
            if(cancel.cancelled()||!sig.equals(nativeSignature(p.project,data,Sample4PagePlan.MODE)))
                throw new JSONException("Native inputs changed");
            data.put("videoProductionRoute",NATIVE_ROUTE);
            data.put("nativePreparedScenes",n);
            data.put("nativePreparedSignature",sig);
        }))throw new IOException("Native preparation checkpoint could not be saved");
        return n;
    }
    static ArtifactVerifier.ArtifactCheckResult verify(ArtifactVerifier v,File f,String sha,long duration)throws IOException{
        ArtifactVerifier.ArtifactCheckResult a=v.verifyFinalMp4Output(f,sha);
        if(!a.verified||a.width!=1920||a.height!=1080||!a.hasAudioTrack||!a.hasVideoTrack||duration<=0||
            Math.abs(a.durationMs-duration)>Math.max(600,Math.min(1200,duration/100)))
            throw new IOException("Final MP4 not verified: "+a.detail+"; expected 1920x1080, audio, "+duration+"ms");
        return a;
    }
    /** Re-verifies an already-rendered valid MP4 in place (zero re-encode) and persists structured
     * encodedVerification + canonical contract fields without touching the MP4 file. */
    JSONObject reverifyExistingFinal(String id,File existingMp4,JSONObject finalVid,Cancellation cancel,Progress progress)throws Exception{
        check(cancel);
        ProjectRepository.ProjectResult p=repo.loadProject(id);
        if(!p.ok||p.project==null||!repo.verifyProjectAudio(id).verified)
            throw new IOException("Original voice-over not verified");
        JSONObject art=repo.loadWorkflowArtifacts(id);
        if(art==null)throw new IOException("Workflow artifacts missing");
        JSONArray rows=art.optJSONArray("scenes");
        int n=art.optInt("sceneCount",0);
        if(n<1||rows==null||rows.length()!=n)
            throw new IOException(Sample4FinalVerificationContract.CODE_SCENE_ORDER_INVALID+": Scene artifacts incomplete");
        List<String> scripts=new ArrayList<>(n);
        List<Integer> orderedSceneNums=new ArrayList<>(n);
        for(int i=0;i<n;i++){
            check(cancel);
            JSONObject row=rows.optJSONObject(i);
            if(row==null||row.optInt("sceneNumber",-1)!=i+1)
                throw new IOException(Sample4FinalVerificationContract.CODE_SCENE_ORDER_INVALID+": Scene order mismatch at "+(i+1));
            scripts.add(row.optString("scriptExcerpt"));
            orderedSceneNums.add(i+1);
        }
        File voice=repo.resolveArtifactFile(id,p.project.voiceOverRelativePath);
        if(voice==null||!voice.isFile())throw new IOException("Original voice-over missing");
        AudioInfo info=exporter.inspect(voice);
        Sample4NarrationClock clock=null;
        try{clock=exporter.narrationClock(voice,info,cancel);}
        catch(InterruptedException interrupted){throw interrupted;}
        catch(Exception ignored){}
        Sample4WordAlignmentStore.LoadedAlignment loadedAlign=Sample4WordAlignmentStore.loadFullForProject(repo,id);
        String alignCacheReason=loadedAlign==null?"NO_CACHE"
            :loadedAlign.cacheValidationReason(p.project.voiceOverSha256,p.project.scriptSha256,orderedSceneNums);
        boolean alignCacheHit="VALID".equals(alignCacheReason);
        String alignFp=alignCacheHit?loadedAlign.fingerprint():"none";
        exporter.setWordAlignments(alignCacheHit?loadedAlign.wordSpans:Collections.emptyMap());
        exporter.setOrderedWordAlignments(alignCacheHit?loadedAlign.orderedWords:Collections.emptyMap());
        exporter.setAlignmentMetadata(
            alignCacheHit?loadedAlign.modelId:"",alignCacheHit,alignCacheReason,
            alignFp,
            alignCacheHit?loadedAlign.avgConfidence:0.0,alignCacheHit?loadedAlign.exactWordRatio:0.0
        );
        // V1026: Recover authoritative timeline from persisted Step 8 schedule OR non-pixel legacy traces
        // (sample3dQualityReport.scenes + sample4SfxCues + embeddedTextHandling + sceneTimeline).
        Sample4AuthoritativeTimeline.LoadedTimeline authTimeline=
            Sample4AuthoritativeTimeline.loadFromArtifactsAndFinalMeta(
                finalVid,art,orderedSceneNums,p.project.voiceOverSha256,p.project.scriptSha256,alignFp);
        exporter.setAuthoritativeTimeline(authTimeline);
        // Prefer exact scene timeline persisted with the existing MP4 + original narration clock.
        LocalFinalEditPlan plan=planFromPersistedOrAlign(finalVid,orderedSceneNums,scripts,loadedAlign,alignCacheHit,info,clock);
        File diagDir=repo.resolveArtifactFile(id,"artifacts/verifier_diagnostics");
        Sample4EncodedVisualVerifier.VerificationReport report=
            exporter.reverifyExistingMp4(existingMp4,voice,info,plan,scripts,diagDir,cancel,progress);
        JSONObject reportJson=report.toJson();
        Sample4FinalVerificationContract.ReverifyDecision decision=
            Sample4FinalVerificationContract.evaluateStep9ReverifyDecision(reportJson,n);
        if(!decision.isVerified()){
            // Archive any stale historical PASS report (e.g. V1023) and expose current honest V1028 scan results
            // without modifying or deleting the existing MP4 file. Never store failureClass="NONE".
            String honestCode=decision.code;
            reportJson.put("failureClass",honestCode);
            reportJson.put("finalMp4Verified",false);
            String ckptTag="";
            if(report.checkpointStats!=null){
                ckptTag=" · ckptReused="+report.checkpointStats.optInt("reusedStrictScenes",0)
                    +" · batches="+report.checkpointStats.optInt("batchesCompleted",0);
            }
            String currentSummary=report.encodedPixelVerifiedScenes+"/"+report.totalScenesValidated
                +" pixelVerified · "+report.failedScenes.size()+" failed"
                +(report.evidenceGapScenes.isEmpty()?"":(" · evidenceGaps="+report.evidenceGapScenes.size()))
                +" · parts="+report.affectedParts+" · "+honestCode
                +ckptTag
                +" · timeline="+report.timelineSource;
            repo.updateWorkflowArtifacts(id,data->{
                JSONObject cur=data.optJSONObject("finalExportedVideo");
                if(cur!=null&&finalVid.optString("sha256").equalsIgnoreCase(cur.optString("sha256"))){
                    Sample4FinalVerificationContract.archiveHistoricalVerificationReport(
                        cur,reportJson,JarvisVersionInfo.ENGINE_VERSION,"SUPERSEDED_BY_V1028_REVERIFY_SCAN");
                    cur.put("lastReverifyReport",new JSONObject(reportJson.toString()));
                    if(report.checkpointStats!=null){
                        cur.put("verificationCheckpointStats",new JSONObject(report.checkpointStats.toString()));
                    }
                    cur.put("lastReverifyTimelineSource",report.timelineSource);
                    cur.put("lastReverifyAtMs",System.currentTimeMillis());
                    cur.put("currentVerificationEngine",JarvisVersionInfo.ENGINE_VERSION);
                    cur.put("currentVerificationStatus","UNVERIFIED");
                    cur.put("currentVerificationFailureReason",decision.detail);
                    cur.put("lastVerificationErrorCode",honestCode);
                    cur.put("lastVerificationError",decision.detail);
                    cur.put("currentVerificationSummary",currentSummary);
                    cur.put("qualitySummary",currentSummary);
                    data.put("finalExportedVideo",cur);
                }
            });
            return reportJson;
        }
        // All real pixel, PTS, calibration, coverage, and error checks genuinely passed — normalize stale flags if needed.
        if(decision.normalizedPassFlag){
            reportJson.put("finalMp4Verified",true);
            reportJson.put("timingBasis",Sample4QualityReport.TIMING_BASIS_ENCODED_PIXEL);
            reportJson.put("failureClass",Sample4EncodedVisualVerifier.FAIL_CLASS_NONE);
            reportJson.put("remainingUnresolvedErrors",0);
        }
        Sample4FinalVerificationContract.ReportCheck rc=
            Sample4FinalVerificationContract.validateEncodedReport(reportJson,n);
        if(!rc.valid)throw new IOException(rc.code+": "+rc.detail);
        final boolean migratedLegacy=authTimeline.isMigratedLegacy();
        final JSONObject migratedAuthJson=migratedLegacy?authTimeline.toAuthoritativeJson():null;
        final String currentPassSummary=report.encodedPixelVerifiedScenes+"/"+report.totalScenesValidated
            +" ENCODED_PIXEL_VERIFIED ("+JarvisVersionInfo.ENGINE_VERSION+") · timeline="+report.timelineSource
            +(migratedLegacy?" (migrated from legacy traces, zero re-encode)":"");
        boolean saved=repo.updateWorkflowArtifacts(id,data->{
            JSONObject cur=data.optJSONObject("finalExportedVideo");
            if(cur==null||!finalVid.optString("sha256").equalsIgnoreCase(cur.optString("sha256")))
                throw new JSONException("Final MP4 changed during re-verification");
            Sample4FinalVerificationContract.archiveHistoricalVerificationReport(
                cur,reportJson,JarvisVersionInfo.ENGINE_VERSION,
                migratedLegacy?"LEGACY_TIMELINE_MIGRATED_AND_VERIFIED":"REVERIFIED_CURRENT");
            if(migratedAuthJson!=null&&migratedAuthJson.length()>0){
                cur.put("authoritativeTimeline",migratedAuthJson);
                if(authTimeline.migrationProvenance!=null){
                    cur.put("legacyTimelineMigration",new JSONObject(authTimeline.migrationProvenance.toString()));
                }
            }
            cur.put("currentVerificationEngine",JarvisVersionInfo.ENGINE_VERSION);
            cur.put("currentVerificationStatus","VERIFIED");
            cur.put("currentVerificationFailureReason","");
            cur.put("currentVerificationSummary",currentPassSummary);
            cur.put("qualitySummary",currentPassSummary);
            if(report.checkpointStats!=null){
                cur.put("verificationCheckpointStats",new JSONObject(report.checkpointStats.toString()));
            }
            cur.put("lastReverifyTimelineSource",report.timelineSource);
            cur.put("lastReverifyAtMs",System.currentTimeMillis());
            // Clear stale failure / recovery states ONLY after genuine verification success.
            cur.remove("lastReverifyReport");
            cur.remove("v1026RecoveryState");
            cur.remove("v1027RecoveryState");
            cur.remove("v1028RecoveryState");
            cur.remove("lastVerificationError");
            cur.remove("lastVerificationErrorCode");
            Sample4FinalVerificationContract.applyVerifiedContractMigration(cur,reportJson,cur.optString("renderMode"));
            data.put("finalExportedVideo",cur);
        });
        if(!saved)throw new IOException("Could not persist re-verified metadata");
        return reportJson;
    }

    /**
     * V1025 selective render-part recovery: re-renders ONLY the affected render part(s)
     * while preserving valid unaffected parts and keeping the existing MP4 intact until
     * the newly stitched candidate MP4 passes ALL 133 scenes of ENCODED_PIXEL_VERIFIED.
     */
    JSONObject repairAffectedPartsForFinal(
        String id,File existingMp4,JSONObject finalVid,List<Integer> affectedParts,
        Cancellation cancel,Progress progress
    )throws Exception{
        return repairAffectedPartsForFinal(id,existingMp4,finalVid,affectedParts,
            Sample4FinalVerificationContract.RECOVERY_ACTION_REPAIR_GENUINE_DEFECT,cancel,progress);
    }

    /**
     * V1026 selective render-part recovery: re-renders ONLY the affected render part(s)
     * while preserving valid unaffected parts (e.g., Part 5) and keeping the existing MP4
     * intact until the newly stitched candidate MP4 passes ALL scenes of ENCODED_PIXEL_VERIFIED.
     */
    JSONObject repairAffectedPartsForFinal(
        String id,File existingMp4,JSONObject finalVid,List<Integer> affectedParts,
        String recoveryMode,Cancellation cancel,Progress progress
    )throws Exception{
        check(cancel);
        if(affectedParts==null||affectedParts.isEmpty())
            throw new IOException("No affected render parts specified for selective recovery");
        ProjectRepository.ProjectResult p=repo.loadProject(id);
        if(!p.ok||p.project==null||!repo.verifyProjectAudio(id).verified)
            throw new IOException("Original voice-over not verified");
        JSONObject art=repo.loadWorkflowArtifacts(id);
        if(art==null)throw new IOException("Workflow artifacts missing");
        String sig=nativeSignature(p.project,art,Sample4PagePlan.MODE);
        if(sig.isEmpty())throw new IOException("Missing native input signature or ordered source artwork");
        List<File> artwork=verifiedArtwork(id,art,cancel);
        JSONArray rows=art.optJSONArray("scenes");
        int n=art.optInt("sceneCount",0);
        if(n<1||rows==null||rows.length()!=n)
            throw new IOException(Sample4FinalVerificationContract.CODE_SCENE_ORDER_INVALID+": Scene artifacts incomplete");
        List<String> scripts=new ArrayList<>(n);
        List<Integer> orderedSceneNums=new ArrayList<>(n);
        for(int i=0;i<n;i++){
            check(cancel);
            JSONObject row=rows.optJSONObject(i);
            if(row==null||row.optInt("sceneNumber",-1)!=i+1)
                throw new IOException(Sample4FinalVerificationContract.CODE_SCENE_ORDER_INVALID+": Scene order mismatch at "+(i+1));
            scripts.add(row.optString("scriptExcerpt"));
            orderedSceneNums.add(i+1);
        }
        File voice=repo.resolveArtifactFile(id,p.project.voiceOverRelativePath);
        if(voice==null||!voice.isFile())throw new IOException("Original voice-over missing");
        AudioInfo info=exporter.inspect(voice);
        Sample4NarrationClock clock=null;
        try{clock=exporter.narrationClock(voice,info,cancel);}
        catch(InterruptedException interrupted){throw interrupted;}
        catch(Exception ignored){}
        Sample4WordAlignmentStore.LoadedAlignment loadedAlign=Sample4WordAlignmentStore.loadFullForProject(repo,id);
        String alignCacheReason=loadedAlign==null?"NO_CACHE"
            :loadedAlign.cacheValidationReason(p.project.voiceOverSha256,p.project.scriptSha256,orderedSceneNums);
        boolean alignCacheHit="VALID".equals(alignCacheReason);
        String alignFp=alignCacheHit?loadedAlign.fingerprint():"none";
        exporter.setWordAlignments(alignCacheHit?loadedAlign.wordSpans:Collections.emptyMap());
        exporter.setOrderedWordAlignments(alignCacheHit?loadedAlign.orderedWords:Collections.emptyMap());
        exporter.setAlignmentMetadata(
            alignCacheHit?loadedAlign.modelId:"",alignCacheHit,alignCacheReason,
            alignFp,
            alignCacheHit?loadedAlign.avgConfidence:0.0,alignCacheHit?loadedAlign.exactWordRatio:0.0
        );
        Sample4AuthoritativeTimeline.LoadedTimeline authTimeline=
            Sample4AuthoritativeTimeline.loadFromArtifactsAndFinalMeta(
                finalVid,art,orderedSceneNums,p.project.voiceOverSha256,p.project.scriptSha256,alignFp);
        exporter.setAuthoritativeTimeline(authTimeline);
        LocalFinalEditPlan plan=planFromPersistedOrAlign(finalVid,orderedSceneNums,scripts,loadedAlign,alignCacheHit,info,clock);
        if(!cache.isDirectory()&&!cache.mkdirs())throw new IOException("Cache unavailable");
        File checkpoints=repo.resolveArtifactFile(id,"artifacts/native_render/"+sig);
        File normalizedDir=repo.resolveArtifactFile(id,"artifacts/native_normalized");
        File temp=File.createTempFile("jarvis-repair-",".mp4",cache);
        File saved=null;
        boolean committed=false;
        try{
            progress.report("SELECTIVE_REPAIR_PARTS_"+affectedParts);
            final boolean preserveBgm=finalVid!=null&&finalVid.optBoolean("backgroundMusicAllowed",false);
            exporter.setSceneBackgroundMusicEnabled(preserveBgm);
            Sample4EncodedVisualVerifier.VerificationReport report=exporter.repairAffectedParts(
                existingMp4,artwork,scripts,voice,info,plan,affectedParts,temp,checkpoints,normalizedDir,cancel,progress);
            JSONObject reportJson=report.toJson();
            final JSONObject repairedBgm=exporter.sceneBackgroundMusicReport();
            if(preserveBgm && (repairedBgm==null || !repairedBgm.optBoolean("applied",false))){
                throw new IOException("Existing BGM could not be preserved; original MP4 retained");
            }
            if(!report.finalMp4Verified){
                return reportJson;
            }
            check(cancel);
            String sha=ProjectRepository.computeSha256Hex(temp);
            ArtifactVerifier.ArtifactCheckResult preCheck=verify(verifier,temp,sha,info.duration);
            String name="JARVIS_Final_"+UUID.randomUUID()+".mp4";
            try(FileInputStream in=new FileInputStream(temp)){saved=repo.saveArtifactFromStream(id,"final",name,in);}
            ArtifactVerifier.ArtifactCheckResult savedCheck=verify(verifier,saved,sha,info.duration);
            check(cancel);
            JSONObject authJson=exporter.authoritativeTimelineJson();
            JSONArray timeline=new JSONArray();
            for(LocalFinalEditPlan.Scene scene:plan.scenes){
                timeline.put(new JSONObject().put("sceneNumber",scene.number).put("startMs",scene.start)
                    .put("endMs",scene.end).put("sourceDurationMs",scene.source)
                    .put("estimatedSpeechStartMs",scene.speechStart()).put("estimatedSpeechEndMs",scene.speechEnd()));
            }
            boolean ok=repo.updateWorkflowArtifacts(id,data->{
                JSONObject prior=data.optJSONObject("finalExportedVideo");
                if(prior!=null&&!name.equals(prior.optString("fileName"))){
                    data.put("previousFinalExportedVideo",new JSONObject(prior.toString()));
                    JSONArray history=data.optJSONArray("finalVideoHistory");
                    if(history==null)history=new JSONArray();
                    history.put(new JSONObject().put("fileName",prior.optString("fileName"))
                        .put("relativePath",prior.optString("relativePath"))
                        .put("sha256",prior.optString("sha256"))
                        .put("renderMode",prior.optString("renderMode"))
                        .put("durationMs",prior.optLong("durationMs"))
                        .put("archivedAtMs",System.currentTimeMillis()));
                    while(history.length()>5)history.remove(0);
                    data.put("finalVideoHistory",history);
                }
                JSONObject meta=prior!=null?new JSONObject(prior.toString()):new JSONObject();
                Sample4FinalVerificationContract.archiveHistoricalVerificationReport(
                    meta,reportJson,JarvisVersionInfo.ENGINE_VERSION,"SUPERSEDED_BY_V1026_SELECTIVE_REPAIR");
                JSONObject verifiedFields=savedCheck.toJson();
                Iterator<String> keys=verifiedFields.keys();
                while(keys.hasNext()){String k=keys.next();meta.put(k,verifiedFields.get(k));}
                String repairedSummary=report.encodedPixelVerifiedScenes+"/"+report.totalScenesValidated
                    +" ENCODED_PIXEL_VERIFIED ("+JarvisVersionInfo.ENGINE_VERSION+") · repairedParts="+affectedParts
                    +" · reusedParts="+report.verifiedPartsReused+" · "+recoveryMode;
                meta.put("fileName",name)
                    .put("relativePath","artifacts/final/"+name)
                    .put("sha256",sha)
                    .put("sizeBytes",savedCheck.sizeBytes)
                    .put("width",preCheck.width)
                    .put("height",preCheck.height)
                    .put("durationMs",savedCheck.durationMs)
                    .put("inputSignature",sig)
                    .put("engineVersion",JarvisVersionInfo.ENGINE_VERSION)
                    .put("engineVersionCode",JarvisVersionInfo.ENGINE_CODE)
                    .put("apkVersion",JarvisVersionInfo.DEFAULT_PACKAGE_VERSION_NAME)
                    .put("apkVersionCode",JarvisVersionInfo.DEFAULT_PACKAGE_VERSION_CODE)
                    .put("verified",true)
                    .put("sceneTimeline",timeline)
                    .put("selectivelyRepairedParts",new JSONArray(affectedParts))
                    .put("verifiedRenderParts",report.verifiedPartsReused+report.partsRegenerated)
                    .put("recoveryMode",recoveryMode!=null?recoveryMode:"")
                    .put("repairedFromSha256",finalVid!=null?finalVid.optString("sha256"):"")
                    .put("currentVerificationEngine",JarvisVersionInfo.ENGINE_VERSION)
                    .put("currentVerificationStatus","VERIFIED")
                    .put("currentVerificationSummary",repairedSummary)
                    .put("qualitySummary",repairedSummary)
                    .put("verifiedAtMs",System.currentTimeMillis());
                if(authJson!=null&&authJson.length()>0){
                    authJson.put("originalVoiceOverSha256",p.project.voiceOverSha256);
                    authJson.put("originalScriptSha256",p.project.scriptSha256);
                    meta.put("authoritativeTimeline",authJson);
                }
                if(preserveBgm){
                    if(!AndroidSceneBackgroundMusic.validReport(repairedBgm,timeline))
                        throw new JSONException("Repaired BGM timeline is invalid");
                    meta.put("sceneBackgroundMusic",repairedBgm).put("backgroundMusicAllowed",true);
                }
                Sample4FinalVerificationContract.applyVerifiedContractMigration(meta,reportJson,meta.optString("renderMode"));
                data.put("finalExportedVideo",meta);
            });
            if(!ok)throw new IOException("Could not save selectively repaired final metadata");
            committed=true;
            if(checkpoints!=null)removeRenderCheckpoints(checkpoints);
            return reportJson;
        }finally{
            temp.delete();
            if(!committed&&saved!=null)saved.delete();
        }
    }

    private static LocalFinalEditPlan planFromPersistedOrAlign(
        JSONObject finalVid,List<Integer> orderedSceneNums,List<String> scripts,
        Sample4WordAlignmentStore.LoadedAlignment loadedAlign,boolean alignCacheHit,AudioInfo info,
        Sample4NarrationClock clock
    ){
        JSONArray tl=finalVid!=null?finalVid.optJSONArray("sceneTimeline"):null;
        if(tl!=null&&tl.length()==orderedSceneNums.size()){
            List<Long> durs=new ArrayList<>(tl.length());
            boolean valid=true;
            for(int i=0;i<tl.length();i++){
                JSONObject row=tl.optJSONObject(i);
                if(row==null||row.optInt("sceneNumber",-1)!=i+1){valid=false;break;}
                long d=row.optLong("sourceDurationMs",row.optLong("endMs",0L)-row.optLong("startMs",0L));
                if(d<=0L){valid=false;break;}
                durs.add(d);
            }
            if(valid){
                return LocalFinalEditPlan.createWithExactSegments(orderedSceneNums,scripts,durs,clock);
            }
        }
        List<Long> alignedDurations=(alignCacheHit
            &&!HindiScriptForcedAligner.METHOD_ACOUSTIC_FALLBACK.equals(loadedAlign.alignmentMethod))
            ?loadedAlign.orderedDurationsFor(orderedSceneNums):null;
        if(alignedDurations!=null){
            return LocalFinalEditPlan.createWithExactSegments(orderedSceneNums,scripts,alignedDurations,clock);
        }
        return LocalFinalEditPlan.createNative(scripts,info.duration,clock);
    }
    /**
     * Builds a disciplined, non-overlapping Sample 4 SFX cue list (SOFT_POP, CLICK, WHOOSH, SWIPE)
     * at exact 15% volume aligned to caption/element reveals and scene scroll boundaries.
     */
    static List<SoundEffectSynthesizer.SfxCue> buildSample4SfxCues(LocalFinalEditPlan plan){
        if(plan==null||plan.scenes.isEmpty())return Collections.emptyList();
        List<SoundEffectSynthesizer.SfxCue> raw=new ArrayList<>();
        for(int i=0;i<plan.scenes.size();i++){
            LocalFinalEditPlan.Scene scene=plan.scenes.get(i);
            int revealIndex=0;
            for(LocalFinalEditPlan.Cue cue:plan.cues){
                if(cue.start<scene.start||cue.start>=scene.end)continue;
                Sample4StyleProfile.SfxType type;
                String reason;
                if(revealIndex==0){
                    type=Sample4StyleProfile.SfxType.SOFT_POP;
                    reason="scene_"+scene.number+"_headline_reveal";
                }else if(revealIndex%3==1){
                    type=Sample4StyleProfile.SfxType.CLICK;
                    reason="scene_"+scene.number+"_reveal_"+revealIndex;
                }else if(revealIndex%3==2){
                    type=Sample4StyleProfile.SfxType.WHOOSH;
                    reason="scene_"+scene.number+"_highlight_"+revealIndex;
                }else{
                    type=Sample4StyleProfile.SfxType.SOFT_POP;
                    reason="scene_"+scene.number+"_popup_"+revealIndex;
                }
                raw.add(new SoundEffectSynthesizer.SfxCue(type,cue.start,Sample4StyleProfile.SFX_VOLUME_RATIO,reason));
                revealIndex++;
            }
            if(i<plan.scenes.size()-1){
                long transTs=Math.max(scene.start,scene.end-Sample4StyleProfile.DEFAULT_TRANSITION_MS);
                raw.add(new SoundEffectSynthesizer.SfxCue(
                    Sample4StyleProfile.SfxType.SWIPE,
                    transTs,
                    Sample4StyleProfile.SFX_VOLUME_RATIO,
                    "scene_"+scene.number+"_to_"+(scene.number+1)+"_scroll_transition"
                ));
            }
        }
        raw.sort((a,b)->Long.compare(a.timestampMs,b.timestampMs));
        List<SoundEffectSynthesizer.SfxCue> filtered=new ArrayList<>(raw.size());
        for(SoundEffectSynthesizer.SfxCue cue:raw){
            if(filtered.isEmpty()){
                filtered.add(cue);
                continue;
            }
            SoundEffectSynthesizer.SfxCue prev=filtered.get(filtered.size()-1);
            if(cue.timestampMs-prev.timestampMs>=SoundEffectSynthesizer.MIN_SFX_SPACING_MS){
                filtered.add(cue);
            }else if(cue.type==Sample4StyleProfile.SfxType.SWIPE&&prev.type!=Sample4StyleProfile.SfxType.SWIPE){
                filtered.set(filtered.size()-1,cue);
            }
        }
        return filtered;
    }
    static List<SoundEffectSynthesizer.SfxCue> nativePageSfxCues(LocalFinalEditPlan plan,List<String> scripts){
        return nativePageSfxCues(plan,scripts,Collections.emptySet());
    }
    static List<SoundEffectSynthesizer.SfxCue> nativePageSfxCues(LocalFinalEditPlan plan,List<String> scripts,Set<Integer> artworkScenes){
        return nativePageSfxCues(plan,scripts,artworkScenes,Collections.emptyMap());
    }
    static List<SoundEffectSynthesizer.SfxCue> nativePageSfxCues(LocalFinalEditPlan plan,List<String> scripts,Set<Integer> artworkScenes,Map<Integer,Sample4SourceTimeline> clocks){
        List<SoundEffectSynthesizer.SfxCue> raw=new ArrayList<>();
        for(int i=0;i<plan.scenes.size();i++){
            LocalFinalEditPlan.Scene scene=plan.scenes.get(i);
            Sample4MotionPlan.Page page=Sample4MotionPlan.create(scene,scripts.get(i));
            long scroll=Sample4PagePlan.scrollStart(scene);
            String sceneId="scene_"+scene.number+"_";
            if(!page.heading.isEmpty())addCue(raw,page.headingAt,scroll,Sample4StyleProfile.SfxType.SOFT_POP,sceneId+"headline");
            Sample4SourceTimeline clock=clocks.get(scene.number);
            if(clock!=null){
                for(int k=0;k<clock.reveals.size();k++){
                    Sample4ArtworkSlots.Part part=clock.layout.parts.get(k);
                    if(part.supplement&&page.beats.get(part.beat).icon==null)continue;
                    Sample4SourceTimeline.Reveal reveal=clock.reveals.get(k);
                    // Exactly the same timestamp as the first visible whole-object pop.
                    addCue(raw,reveal.start,scroll,Sample4StyleProfile.SfxType.SOFT_POP,sceneId+"source_part_pop");
                }
                for(long at:clock.labelAt)addCue(raw,at,scroll,Sample4StyleProfile.SfxType.CLICK,sceneId+"color_label");
            }else for(Sample4MotionPlan.Beat beat:page.beats){
                boolean raster=artworkScenes.contains(scene.number);
                boolean visual=beat.icon!=null||raster;
                if(!visual){
                    addCue(raw,beat.labelAt,scroll,Sample4StyleProfile.SfxType.SOFT_POP,sceneId+"headline");
                    continue;
                }
                addCue(raw,beat.start,scroll,Sample4StyleProfile.SfxType.WHOOSH,sceneId+"sketch_reveal");
                // Only sound a colour-pop when a real artwork component is rendered.
                if(raster){
                    long fill=beat.start+Math.round((beat.fillEnd-beat.start)*Sample4PagePlan.TRACE_FRACTION);
                    addCue(raw,fill,scroll,Sample4StyleProfile.SfxType.SOFT_POP,sceneId+"sketch_component_fill");
                }else for(int part=0;part<beat.componentCount();part++)
                    addCue(raw,beat.componentFillStart(part),scroll,Sample4StyleProfile.SfxType.SOFT_POP,sceneId+"sketch_component_fill");
                addCue(raw,beat.labelAt,scroll,Sample4StyleProfile.SfxType.CLICK,sceneId+"color_label");
            }
            raw.add(new SoundEffectSynthesizer.SfxCue(Sample4StyleProfile.SfxType.SWIPE,scroll,
                Sample4StyleProfile.SFX_VOLUME_RATIO,sceneId+"scroll_off"));
        }
        // Major reveals and transitions win over decorative accents when the timeline is tight.
        // A SWIPE lasts 340ms, so use its real length rather than a 260ms universal gap.
        raw.sort(Comparator.comparingInt(LocalFinalVideoService::cuePriority).reversed().thenComparingLong(c->c.timestampMs));
        List<SoundEffectSynthesizer.SfxCue> result=new ArrayList<>();
        for(SoundEffectSynthesizer.SfxCue cue:raw){
            boolean overlaps=false;
            for(SoundEffectSynthesizer.SfxCue prev:result){
                SoundEffectSynthesizer.SfxCue earlier=cue.timestampMs<prev.timestampMs?cue:prev;
                long spacing=Math.max(SoundEffectSynthesizer.MIN_SFX_SPACING_MS,earlier.type==Sample4StyleProfile.SfxType.SWIPE?340:0);
                if(Math.abs(cue.timestampMs-prev.timestampMs)<spacing){overlaps=true;break;}
            }
            if(!overlaps)result.add(cue);
        }
        result.sort(Comparator.comparingLong(c->c.timestampMs));
        return result;
    }
    private static int cuePriority(SoundEffectSynthesizer.SfxCue c){
        if(c.type==Sample4StyleProfile.SfxType.SWIPE)return 5;
        if(c.reason.endsWith("source_part_pop"))return 4;
        // Prioritize the visible title and complete label, then a real component colour-pop.
        // The drawing whoosh is optional if it would crowd the pop or click.
        if(c.reason.endsWith("headline")||c.type==Sample4StyleProfile.SfxType.CLICK)return 3;
        if(c.reason.endsWith("sketch_component_fill")||c.type==Sample4StyleProfile.SfxType.SOFT_POP)return 2;
        return 1;
    }
    private static void addCue(List<SoundEffectSynthesizer.SfxCue> cues,long ts,long scroll,Sample4StyleProfile.SfxType type,String reason){
        if(ts>=scroll)return;
        cues.add(new SoundEffectSynthesizer.SfxCue(type,ts,Sample4StyleProfile.SFX_VOLUME_RATIO,reason));
    }
    /** Native BGM rendering must not silently return a pre-BGM final with the same visual inputs. */
    static boolean canReuseFinalForAudioMode(JSONObject old,boolean bgmRequired){
        return !bgmRequired || (old!=null && old.optBoolean("backgroundMusicAllowed",false)
            && AndroidSceneBackgroundMusic.validReport(old.optJSONObject("sceneBackgroundMusic"),old.optJSONArray("sceneTimeline")));
    }
    // A final encoded before this visual policy must not satisfy a new Sample 4 render request.
    static boolean canReuseFinalForIntroPolicy(JSONObject old,boolean required){
        return !required || (old!=null && Sample4IntroArtwork.POLICY.equals(old.optString("sceneIntroPolicy")));
    }
    ArtifactVerifier.ArtifactCheckResult render(String id,Cancellation cancel,Progress progress)throws Exception{
        check(cancel);
        ProjectRepository.ProjectResult p=repo.loadProject(id);
        if(!p.ok||p.project==null||!repo.verifyProjectAudio(id).verified)throw new IOException("Original voice-over not verified");
        JSONObject art=repo.loadWorkflowArtifacts(id);if(art==null)throw new IOException("Workflow data missing");
        JSONArray clips=art.optJSONArray("generatedClips"),rows=art.optJSONArray("scenes");
        boolean pages=exporter.usesSample4Pages();
        boolean direct=pages;
        int n=art.optInt("sceneCount");
        if(n<1||rows==null||rows.length()!=n||(!direct&&(clips==null||clips.length()!=n)))
            throw new IOException("All ordered scenes and required assets must be present");
        List<File> files=new ArrayList<>();List<Long> durations=new ArrayList<>();List<String> scripts=new ArrayList<>();
        for(int i=0;i<n;i++){
            check(cancel);JSONObject row=rows.optJSONObject(i);
            if(row==null||row.optInt("sceneNumber")!=i+1)throw new IOException("Scene order mismatch");
            scripts.add(row.optString("scriptExcerpt"));
            if(!direct){
                JSONObject clip=clips.optJSONObject(i);
                if(clip==null||clip.optInt("sceneNumber")!=i+1)throw new IOException("Clip order mismatch");
                String sha=clip.optString("sha256");if(sha.length()!=64)throw new IOException("Missing clip SHA-256");
                File f=repo.resolveArtifactFile(id,clip.optString("relativePath"));
                ArtifactVerifier.ArtifactCheckResult a=verifier.verifyFlowLandscapeClipFile(f,sha);
                if(!a.verified)throw new IOException("Scene "+(i+1)+": "+a.detail);
                files.add(f);durations.add(a.durationMs);
            }
        }
        StringBuilder all=new StringBuilder();for(String s:scripts){if(all.length()>0)all.append(' ');all.append(s);}
        if(!LocalFinalEditPlan.normalize(all.toString()).equals(LocalFinalEditPlan.normalize(p.project.originalScript)))throw new IOException("Scene script differs from original");
        File voice=repo.resolveArtifactFile(id,p.project.voiceOverRelativePath);
        if(voice==null||!voice.isFile())throw new IOException("Original voice-over missing");
        AudioInfo info=exporter.inspect(voice);
        Sample4NarrationClock clock=null;
        if(pages){
            progress.report("SAMPLE4_ANALYZING_NARRATION_PAUSES");
            try{clock=exporter.narrationClock(voice,info,cancel);}
            catch(InterruptedException interrupted){throw interrupted;}
            catch(Exception unsupported){progress.report("SAMPLE4_SCRIPT_TIMING_FALLBACK");}
        }
        List<Integer> orderedSceneNums=new ArrayList<>(n);
        for(int i=0;i<n;i++)orderedSceneNums.add(i+1);
        Sample4WordAlignmentStore.LoadedAlignment loadedAlign=pages?Sample4WordAlignmentStore.loadFullForProject(repo,id):null;
        String alignCacheReason=loadedAlign==null?"NO_CACHE"
            :loadedAlign.cacheValidationReason(p.project.voiceOverSha256,p.project.scriptSha256,orderedSceneNums);
        boolean alignCacheHit="VALID".equals(alignCacheReason);
        List<Long> alignedDurations=(direct&&alignCacheHit
            &&!HindiScriptForcedAligner.METHOD_ACOUSTIC_FALLBACK.equals(loadedAlign.alignmentMethod))
            ?loadedAlign.orderedDurationsFor(orderedSceneNums):null;
        LocalFinalEditPlan prepared;
        try{
            if(alignedDurations!=null)prepared=LocalFinalEditPlan.createWithExactSegments(orderedSceneNums,scripts,alignedDurations,clock);
            else prepared=direct?LocalFinalEditPlan.createNative(scripts,info.duration,clock):LocalFinalEditPlan.create(scripts,durations,info.duration,clock);
        }catch(IllegalArgumentException timingError){
            if(clock==null)throw timingError;
            prepared=direct?LocalFinalEditPlan.createNative(scripts,info.duration,null):LocalFinalEditPlan.create(scripts,durations,info.duration);
        }
        final LocalFinalEditPlan plan=prepared;
        String sig=direct?nativeSignature(p.project,art,Sample4PagePlan.MODE):signature(p.project,clips);
        if(sig.isEmpty())throw new IOException("Missing input signature or ordered source artwork");
        List<File> artwork=direct?verifiedArtwork(id,art,cancel):Collections.emptyList();
        if(sig.isEmpty())throw new IOException("Missing input signature");
        JSONObject old=art.optJSONObject("finalExportedVideo");
        if(old!=null&&SOURCE.equals(old.optString("source"))&&sig.equals(old.optString("inputSignature"))&&old.optString("sha256").length()==64
                &&canReuseFinalForAudioMode(old,pages&&exporter.supportsSceneBackgroundMusic())
                &&canReuseFinalForIntroPolicy(old,pages&&exporter.supportsSceneIntroArtwork())){
            try{return verify(verifier,repo.resolveArtifactFile(id,old.optString("relativePath")),old.optString("sha256"),info.duration);}catch(IOException ignored){}
        }
        if(!cache.isDirectory()&&!cache.mkdirs())throw new IOException("Cache unavailable");
        cleanupStaleTempFiles(cache,2L*60L*60L*1000L);
        File checkpoints=pages&&LongVideoExportPlan.segmented(info.duration)
            ?repo.resolveArtifactFile(id,"artifacts/native_render/"+sig):null;
        if(pages&&LongVideoExportPlan.segmented(info.duration)&&checkpoints==null)
            throw new IOException("Long-video render checkpoint path unavailable");
        File normalizedDir=pages?repo.resolveArtifactFile(id,"artifacts/native_normalized"):null;
        File temp=File.createTempFile("jarvis-final-",".mp4",cache),saved=null;boolean committed=false;
        Map<Integer,Map<String,Sample4WordSyncPlan.AlignedSpan>> wordAlignments=(pages&&alignCacheHit)?loadedAlign.wordSpans:Collections.emptyMap();
        Map<Integer,List<Sample4WordAlignmentStore.AlignedWordEntry>> orderedWordAlignments=(pages&&alignCacheHit)?loadedAlign.orderedWords:Collections.emptyMap();
        if(pages){
            exporter.setWordAlignments(wordAlignments);
            exporter.setOrderedWordAlignments(orderedWordAlignments);
            exporter.setAlignmentMetadata(
                alignCacheHit?loadedAlign.modelId:"",
                alignCacheHit,
                alignCacheReason,
                alignCacheHit?loadedAlign.fingerprint():"none",
                alignCacheHit?loadedAlign.avgConfidence:0.0,
                alignCacheHit?loadedAlign.exactWordRatio:0.0
            );
        }
        try{
            progress.report("EDITING_1080P_0_PERCENT");
            exporter.setSceneBackgroundMusicEnabled(pages);
            if(pages)exporter.exportArtworkCheckpointed(files,artwork,scripts,voice,info,plan,temp,checkpoints,normalizedDir,cancel,progress);
            else exporter.export(files,voice,info,plan,temp,cancel,progress);
            check(cancel);
            String sha=ProjectRepository.computeSha256Hex(temp);verify(verifier,temp,sha,info.duration);
            String name="JARVIS_Final_"+UUID.randomUUID()+".mp4";
            try(FileInputStream in=new FileInputStream(temp)){saved=repo.saveArtifactFromStream(id,"final",name,in);}
            ArtifactVerifier.ArtifactCheckResult result=verify(verifier,saved,sha,info.duration);check(cancel);
            ProjectRepository.ProjectResult latest=repo.loadProject(id);
            if(!latest.ok||latest.project==null||!repo.verifyProjectAudio(id).verified||!p.project.scriptSha256.equals(latest.project.scriptSha256)||!p.project.voiceOverSha256.equals(latest.project.voiceOverSha256))throw new IOException("Original project changed");
            Set<Integer> adaptive=pages?exporter.adaptiveArtworkScenes():Collections.emptySet();
            List<SoundEffectSynthesizer.SfxCue> sfxCues=pages?nativePageSfxCues(plan,scripts,adaptive,exporter.sourceTimelines()):buildSample4SfxCues(plan);
            JSONArray sfxJson=new JSONArray();
            for(SoundEffectSynthesizer.SfxCue cue:sfxCues)sfxJson.put(cue.toJson());
            List<Integer> recovery=pages?exporter.artworkFallbackScenes():Collections.emptyList();
            if(pages&&(adaptive.size()!=n||!recovery.isEmpty()))throw new IOException("Sample 4 source artwork coverage incomplete");
            JSONArray recoveryJson=new JSONArray();
            for(Integer number:recovery)recoveryJson.put(number);
            JSONArray adaptiveJson=new JSONArray();
            for(Integer number:new TreeSet<>(adaptive))adaptiveJson.put(number);
            JSONArray ocrJson=new JSONArray();
            JSONArray embeddedScenesJson=new JSONArray();
            if(pages)for(Map.Entry<Integer,String> entry:new TreeMap<>(exporter.artworkOcrWarnings()).entrySet()){
                ocrJson.put(new JSONObject().put("sceneNumber",entry.getKey()).put("message",entry.getValue()));
                if(Sample4RecoveryPlan.hasConfirmedEmbeddedText(entry.getValue()))embeddedScenesJson.put(entry.getKey());
            }
            JSONArray partsJson=new JSONArray();
            if(pages)for(Map.Entry<Integer,Sample4SourceTimeline> entry:new TreeMap<>(exporter.sourceTimelines()).entrySet()){
                int originalParts=0,extraParts=0;
                for(Sample4ArtworkSlots.Part part:entry.getValue().layout.parts){
                    if(part.supplement)extraParts++;else originalParts++;
                }
                partsJson.put(new JSONObject().put("sceneNumber",entry.getKey()).put("originalParts",originalParts).put("alignedEmptySlots",extraParts));
            }
            JSONObject meta=result.toJson().put("source",SOURCE).put("fileName",name).put("relativePath","artifacts/final/"+name)
                .put("inputSignature",sig).put("originalVoiceOverSha256",p.project.voiceOverSha256)
                .put("originalScriptSha256",p.project.scriptSha256).put("narrationDurationMs",info.duration)
                .put("voiceOverDurationMs",info.duration)
                .put("aspectRatio","16:9")
                .put("sample4Profile",Sample4StyleProfile.PROFILE_ID)
                .put("sample4ProductionProfile",Sample4StyleProfile.toMetadataJson())
                .put("sfxVolumePercent",Math.round(Sample4StyleProfile.SFX_VOLUME_RATIO*100f))
                .put("sfxCueCount",sfxCues.size())
                .put("backgroundMusicAllowed",Sample4StyleProfile.ALLOW_BACKGROUND_MUSIC)
                .put("voiceOverUnchanged",true)
                .put("sceneOrderVerified",true)
                .put("targetAvSyncDriftMs",Sample4StyleProfile.TARGET_AV_SYNC_DRIFT_MS)
                .put("engineVersion",JarvisVersionInfo.ENGINE_VERSION)
                .put("engineVersionCode",JarvisVersionInfo.ENGINE_CODE)
                .put("apkVersion",JarvisVersionInfo.DEFAULT_PACKAGE_VERSION_NAME)
                .put("apkVersionCode",JarvisVersionInfo.DEFAULT_PACKAGE_VERSION_CODE)
                .put("rendererVersion",pages?Sample4PagePlan.MODE:"LEGACY_CLIP_EDITOR")
                .put("isLegacyRenderer",false)
                .put("renderMode",pages?Sample4PagePlan.MODE:"LEGACY_CLIP_EDITOR")
                .put("inputRoute",direct?NATIVE_ROUTE:"VERIFIED_CLIPS")
                .put("visualCheckTiming",pages?"SETTLED_LABEL_AND_ARTWORK_FRAMES":"NOT_RUN")
                .put("encodedVisualCheck",Sample4FinalVerificationContract.canonicalVisualCheck(pages))
                .put("visualTextSource",pages?"NATIVE_SCRIPT_KEY_PHRASES":"AI_CLIP_WITH_SUBTITLES")
                .put("sourceArtworkPolicy",pages?"ALL_SOURCE_PARTS_RETAINED_SUPPLEMENT_ONLY_EMPTY_ALIGNED_CELL":"NOT_RUN")
                .put("nativeRecoveryScenes",recoveryJson)
                .put("adaptiveArtworkScenes",adaptiveJson)
                .put("artworkTextCheck",pages?"ORIGINAL_ARTWORK_OCR_ADVISORY_NATIVE_LABELS":"NOT_RUN")
                .put("artworkOcrWarnings",ocrJson)
                .put("sourceRevealTiming",pages?(plan.pauseAssisted?"SOURCE_POP_SHARED_AUDIO_PAUSE_ESTIMATE":"SOURCE_POP_SHARED_SCRIPT_ESTIMATE"):"NOT_RUN")
                .put("sourcePartCounts",partsJson)
                .put("narrationAlignment",plan.pauseAssisted?(direct?"GLOBAL_ACTIVE_SPEECH_PAUSE_ESTIMATE":"SCENE_PAUSE_ESTIMATE"):"SCRIPT_PROPORTIONAL_ESTIMATE")
                .put("scrollTiming",pages?"HOLD_THROUGH_NARRATION_PAUSE_WHEN_AVAILABLE":"NOT_RUN")
                .put("subtitleTiming",plan.pauseAssisted?"ESTIMATED_SCRIPT_WITH_AUDIO_PAUSES":"ESTIMATED_FROM_ORIGINAL_SCRIPT").put("subtitleText",pages?"EXACT_SCRIPT_KEY_PHRASES":"EXACT_SCRIPT")
                .put("soundEffects","SAMPLE_4_15_PERCENT").put("generatedClipAudio",direct?"NOT_REQUIRED":"REMOVED").put("verifiedAtMs",System.currentTimeMillis());
            List<Sample4ImageNormalizer.NormalizationMeta> normList=pages?exporter.imageNormalizations():Collections.emptyList();
            JSONArray normalizedJson=new JSONArray();
            int normalizedCount=0;
            for(Sample4ImageNormalizer.NormalizationMeta nm:normList){
                if(nm.wasNormalized()){
                    normalizedCount++;
                    normalizedJson.put(nm.toJson());
                }
            }
            Sample4QualityReport qReport=pages?exporter.qualityReport():null;
            if(pages&&qReport==null){
                qReport=Sample4QualityReport.evaluate(plan,scripts,exporter.artworkOcrWarnings(),exporter.embeddedTextResults(),exporter.sourceTimelines(),wordAlignments,orderedWordAlignments);
            }
            JSONArray embeddedHandlingJson=new JSONArray();
            if(pages)for(Sample4EmbeddedTextHandler.HandlingResult hr:new TreeMap<>(exporter.embeddedTextResults()).values()){
                if(!Sample4EmbeddedTextHandler.ACTION_NONE.equals(hr.action))embeddedHandlingJson.put(hr.toJson());
            }
            meta.put("normalizedImageCount",normalizedCount)
                .put("normalizedImages",normalizedJson)
                .put("originalsPreserved",true)
                .put("sample3dTypography",Sample4Typography.toMetadataJson())
                .put("keywordPolicy","MEANING_BASED_CONTIGUOUS_HINDI_PHRASE_MAX_5_WORDS")
                .put("wordSyncAlignmentMode",qReport!=null?qReport.primaryAlignmentMode:(plan.pauseAssisted?Sample4WordSyncPlan.MODE_ACOUSTIC_PAUSE_ASSISTED:Sample4WordSyncPlan.MODE_PHRASE_FALLBACK))
                .put("wordSyncDescription",Sample4WordSyncPlan.describeMode(qReport!=null?qReport.primaryAlignmentMode:(plan.pauseAssisted?Sample4WordSyncPlan.MODE_ACOUSTIC_PAUSE_ASSISTED:Sample4WordSyncPlan.MODE_PHRASE_FALLBACK)))
                .put("exactWordSyncClaimed",qReport!=null&&Sample4WordSyncPlan.isExactMode(qReport.primaryAlignmentMode))
                .put("alignmentModel",alignCacheHit?loadedAlign.modelId:"")
                .put("alignmentCacheHit",alignCacheHit)
                .put("cacheValidationReason",alignCacheReason)
                .put("avgAlignmentConfidence",alignCacheHit?loadedAlign.avgConfidence:0.0)
                .put("exactWordRatio",alignCacheHit?loadedAlign.exactWordRatio:0.0)
                .put("embeddedTextPolicy","PRESERVE_ORIGINAL_SAFE_MARGIN_CLEAN_OR_SUPPRESS_DUPLICATE")
                .put("embeddedTextScenes",embeddedScenesJson)
                .put("embeddedTextHandling",embeddedHandlingJson)
                .put("sample3dQualityReport",qReport!=null?qReport.toJson():new JSONObject())
                .put("encodedVerification",qReport!=null&&qReport.getEncodedVerificationReport()!=null?qReport.getEncodedVerificationReport().toJson():new JSONObject())
                .put("verificationContractVersion","V1028")
                .put("currentVerificationEngine",JarvisVersionInfo.ENGINE_VERSION)
                .put("currentVerificationStatus",qReport!=null&&qReport.getEncodedVerificationReport()!=null&&qReport.getEncodedVerificationReport().finalMp4Verified?"VERIFIED":"UNVERIFIED")
                .put("currentVerificationSummary",qReport!=null?qReport.compactSummary():"")
                .put("qualitySummary",qReport!=null?qReport.compactSummary():"")
                .put("peakHeapMb",pages?exporter.peakHeapMb():0L)
                .put("measuredAvDriftMs",pages?exporter.measuredAvDriftMs():-1L)
                .put("rawPreTrimDriftMs",pages?exporter.rawPreTrimDriftMs():-1L)
                .put("aacTrimmedPackets",pages?exporter.aacTrimmedPackets():0)
                .put("encoderDelaySamples",pages?exporter.encoderDelaySamples():0)
                .put("encoderPaddingSamples",pages?exporter.encoderPaddingSamples():0)
                .put("audioDurationMs",pages?exporter.audioDurationMs():-1L)
                .put("videoDurationMs",pages?exporter.videoDurationMs():-1L)
                .put("withinOneFrameSync",pages&&exporter.measuredAvDriftMs()>=0L&&exporter.measuredAvDriftMs()<=34L)
                .put("targetAvDriftMs",33L)
                .put("verifiedRenderParts",pages?exporter.verifiedRenderParts():0)
                .put("renderStrategy",pages&&exporter.verifiedRenderParts()>0?"CHECKPOINTED_GLOBAL_CLOCK":"DIRECT");
            JSONArray timeline=new JSONArray();
            for(LocalFinalEditPlan.Scene scene:plan.scenes)timeline.put(new JSONObject().put("sceneNumber",scene.number).put("startMs",scene.start).put("endMs",scene.end).put("sourceDurationMs",scene.source).put("estimatedSpeechStartMs",scene.speechStart()).put("estimatedSpeechEndMs",scene.speechEnd()));
            meta.put("sceneTimeline",timeline);
            if(pages&&exporter.supportsSceneIntroArtwork())
                meta.put("sceneIntroPolicy",Sample4IntroArtwork.POLICY);
            JSONObject bgmReport=exporter.sceneBackgroundMusicReport();
            if(bgmReport!=null){
                boolean mixed=bgmReport.optBoolean("applied",false);
                if(mixed&&!AndroidSceneBackgroundMusic.validReport(bgmReport,timeline))
                    throw new IOException("Scene background music timeline verification failed");
                meta.put("sceneBackgroundMusic",bgmReport).put("backgroundMusicAllowed",mixed);
                JSONObject productionProfile=meta.optJSONObject("sample4ProductionProfile");
                if(productionProfile!=null){
                    productionProfile.put("backgroundMusicAllowed",mixed);
                    if(mixed)productionProfile.put("summary",productionProfile.optString("summary").replace("No BGM","Scene BGM 8%"));
                }
            }
            if(pages){
                JSONObject authJson=exporter.authoritativeTimelineJson();
                if(authJson!=null&&authJson.length()>0)meta.put("authoritativeTimeline",authJson);
            }
            boolean ok=repo.updateWorkflowArtifacts(id,data->{
                if(cancel.cancelled()||!sig.equals(outputSignature(p.project,data,meta)))throw new JSONException("Inputs changed");
                JSONObject prior=data.optJSONObject("finalExportedVideo");
                if(prior!=null&&prior.optBoolean("verified",false)&&!name.equals(prior.optString("fileName"))){
                    data.put("previousFinalExportedVideo",new JSONObject(prior.toString()));
                    JSONArray history=data.optJSONArray("finalVideoHistory");
                    if(history==null)history=new JSONArray();
                    boolean alreadyTracked=false;
                    for(int hi=0;hi<history.length();hi++){
                        JSONObject h=history.optJSONObject(hi);
                        if(h!=null&&prior.optString("fileName").equals(h.optString("fileName"))){alreadyTracked=true;break;}
                    }
                    if(!alreadyTracked){
                        history.put(new JSONObject().put("fileName",prior.optString("fileName"))
                            .put("relativePath",prior.optString("relativePath"))
                            .put("sha256",prior.optString("sha256"))
                            .put("renderMode",prior.optString("renderMode"))
                            .put("durationMs",prior.optLong("durationMs"))
                            .put("archivedAtMs",System.currentTimeMillis()));
                        while(history.length()>5)history.remove(0);
                    }
                    data.put("finalVideoHistory",history);
                }
                if(direct){
                    data.put("videoProductionRoute",NATIVE_ROUTE);
                    data.put("nativePreparedScenes",n);
                    data.put("nativePreparedSignature",sig);
                }
                data.put("sample4ProductionProfile",Sample4StyleProfile.toMetadataJson());
                data.put("sample3dTypography",Sample4Typography.toMetadataJson());
                data.put("sample4SfxCues",sfxJson);
                data.put("finalExportedVideo",meta);
            });
            if(!ok)throw new IOException("Could not save final metadata");
            committed=true;
            // Only after verified final MP4 + metadata are durable may disposable
            // verified chunks be removed. Pause/failure preserves completed parts.
            if(checkpoints!=null)removeRenderCheckpoints(checkpoints);
            progress.report("FINAL_MP4_SAVED");return result;
        }finally{temp.delete();if(!committed&&saved!=null)saved.delete();}
    }
    private static void removeRenderCheckpoints(File directory){
        // Only generated fingerprint folders and known part files, never project inputs.
        File[] children=directory.listFiles();if(children==null)return;
        for(File child:children){
            if(!child.isDirectory()||!child.getName().matches("[0-9a-f]{64}"))continue;
            File[] parts=child.listFiles();if(parts==null)continue;
            for(File part:parts)if(part.isFile()&&part.getName().matches("part-[0-9]{3}\\.(mp4|sha256|pending\\.mp4|pending\\.sha256)"))part.delete();
            child.delete();
        }
        directory.delete();
    }
    /** Safely deletes only orphaned disposable render temp files inside cacheDir older than maxAgeMs. */
    static int cleanupStaleTempFiles(File cacheDir,long maxAgeMs){
        if(cacheDir==null||!cacheDir.isDirectory())return 0;
        File[] files=cacheDir.listFiles();
        if(files==null)return 0;
        long cutoff=System.currentTimeMillis()-Math.max(0L,maxAgeMs);
        int removed=0;
        for(File f:files){
            if(f==null||!f.isFile())continue;
            String n=f.getName();
            boolean disposable=n.startsWith("jarvis-final-")&&n.endsWith(".mp4")
                ||n.startsWith("jarvis-sfx-")&&n.endsWith(".wav")
                ||n.startsWith("jarvis-clock-")&&n.endsWith(".png");
            if(disposable&&f.lastModified()<=cutoff&&f.delete())removed++;
        }
        return removed;
    }

}





