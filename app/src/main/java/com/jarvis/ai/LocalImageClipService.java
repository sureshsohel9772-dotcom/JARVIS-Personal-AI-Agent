package com.jarvis.ai;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.util.Locale;
import org.json.JSONArray;
import org.json.JSONObject;
import org.json.JSONException;

/** Renders and saves a silent clip with the same artifact contract used by the Flow/VN path. */
final class LocalImageClipService {
    private final ProjectRepository repo;
    private final ArtifactVerifier verifier;
    private final File scratch;
    interface Encoder { void encode(File source, File output, int seconds) throws IOException, InterruptedException; }
    private final Encoder encoder;

    LocalImageClipService(ProjectRepository repo, ArtifactVerifier verifier, File scratch, Encoder encoder) {
        this.repo=repo; this.verifier=verifier; this.scratch=scratch; this.encoder=encoder;
    }

    static final long STALE_TEMP_AGE_MS = 30L * 60L * 1000L;

    static int cleanupStaleTempFiles(File dir, String prefix, long maxAgeMs) {
        if (dir == null || !dir.isDirectory()) return 0;
        File[] files = dir.listFiles();
        if (files == null) return 0;
        long cutoff = System.currentTimeMillis() - Math.max(0L, maxAgeMs);
        int deleted = 0;
        for (File f : files) {
            if (f != null && f.isFile() && f.getName().startsWith(prefix) && f.lastModified() <= cutoff) {
                if (f.delete()) deleted++;
            }
        }
        return deleted;
    }

    ArtifactVerifier.ArtifactCheckResult renderAndSave(String projectId, int scene, File source, String sha, int seconds)
        throws IOException, InterruptedException {
        if (!verifier.verifyImageFile(source,sha).verified) throw new IOException("Source image verification failed");
        if (!scratch.isDirectory() && !scratch.mkdirs()) throw new IOException("Encoder cache unavailable");
        cleanupStaleTempFiles(scratch, "jarvis-local-", STALE_TEMP_AGE_MS);
        // Safe resume: reuse an already-verified clip for this exact scene and source image SHA-256.
        JSONObject existingArtifacts = repo.loadWorkflowArtifacts(projectId);
        if (existingArtifacts != null) {
            JSONArray existingClips = existingArtifacts.optJSONArray("generatedClips");
            if (existingClips != null) {
                for (int i = 0; i < existingClips.length(); i++) {
                    JSONObject prior = existingClips.optJSONObject(i);
                    if (prior != null && prior.optInt("sceneNumber", i + 1) == scene
                        && sha.equals(prior.optString("sourceImageSha256"))
                        && prior.optString("sha256").length() == 64) {
                        File existingFile = repo.resolveArtifactFile(projectId, prior.optString("relativePath"));
                        if (existingFile != null && existingFile.isFile()) {
                            try {
                                return checkMedia(existingFile, prior.optString("sha256"), seconds);
                            } catch (IOException ignored) {
                                // Corrupted/incomplete clip — re-encode below.
                            }
                        }
                    }
                }
            }
        }
        File temp=File.createTempFile("jarvis-local-",".mp4",scratch);
        File saved=null;
        boolean committed=false;
        try {
            encoder.encode(source,temp,seconds);
            if (Thread.currentThread().isInterrupted()) throw new InterruptedException("Local animation interrupted");
            String outputSha=ProjectRepository.computeSha256Hex(temp);
            checkMedia(temp,outputSha,seconds);
            String name=String.format(Locale.US,"local_scene_%04d_%d.mp4",scene,System.currentTimeMillis());
            try (FileInputStream in=new FileInputStream(temp)) {
                saved=repo.saveArtifactFromStream(projectId,"clips",name,in);
            }
            ArtifactVerifier.ArtifactCheckResult result=checkMedia(saved,outputSha,seconds);
            if (Thread.currentThread().isInterrupted()) throw new InterruptedException("Local animation interrupted");
            JSONObject entry=result.toJson();
            try {
                entry.put("sceneNumber",scene);entry.put("relativePath","artifacts/clips/"+name);
                entry.put("fileName",name); entry.put("mimeType","video/mp4");
                entry.put("source","local_original_image"); entry.put("sourceImageSha256",sha);
                entry.put("verifiedAtMs",System.currentTimeMillis());
            } catch(JSONException e){throw new IOException("Local metadata failed",e);}
            boolean ok=repo.updateWorkflowArtifacts(projectId,data -> {
                if(!LocalImageAnimationPlan.MODE.equals(data.optString("googleFlowVideoMode",""))) throw new JSONException("Animation mode changed");
                JSONArray clips=data.optJSONArray("generatedClips"), ordered=new JSONArray();
                boolean inserted=false;
                if(clips!=null) for(int i=0;i<clips.length();i++){
                    JSONObject prior=clips.optJSONObject(i);
                    if(prior==null) throw new JSONException("Invalid existing clip");
                    int n=prior.optInt("sceneNumber",i+1);
                    if(n==scene){
                        if(sha.equals(prior.optString("sourceImageSha256"))
                            && prior.optString("sha256").length()==64){
                            throw new JSONException("Scene already verified");
                        }
                        ordered.put(entry);
                        inserted=true;
                        continue;
                    }
                    if(!inserted&&n>scene){ordered.put(entry); inserted=true;}
                    ordered.put(prior);
                }
                if(!inserted)ordered.put(entry);
                data.put("generatedClips",ordered);
                data.put("googleFlowLastImportedScene",scene);
                data.put("googleFlowLastImportedAtMs",System.currentTimeMillis());
                data.put("googleFlowCurrentScene",scene);
                data.put("googleFlowCheckpoint",GoogleFlowStepAutomation.CHECKPOINT_VIDEO_VERIFIED);
            });
            if(!ok) throw new IOException("Local video metadata could not be saved");
            committed=true;
            return result;
        } finally {
            temp.delete();
            if(!committed&&saved!=null)saved.delete();
        }
    }

    private ArtifactVerifier.ArtifactCheckResult checkMedia(File f,String sha,int seconds)throws IOException{
        ArtifactVerifier.ArtifactCheckResult r=verifier.verifyFlowLandscapeClipFile(f,sha);
        if(!r.verified || r.hasAudioTrack || Math.abs(r.durationMs-seconds*1000L)>500)
            throw new IOException("Local video verification failed: "+r.detail+" ("+r.durationMs+"ms, audio="+r.hasAudioTrack+")");
        return r;
    }
}
