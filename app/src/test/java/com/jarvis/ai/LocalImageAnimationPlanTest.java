package com.jarvis.ai;

import org.junit.Test;
import org.junit.Rule;
import org.junit.rules.TemporaryFolder;
import org.json.JSONObject;
import org.json.JSONArray;
import java.io.File;
import java.nio.file.Files;
import java.util.Arrays;
import static org.junit.Assert.*;

public class LocalImageAnimationPlanTest {
    @Rule public TemporaryFolder temp=new TemporaryFolder();

    @Test public void revealsInkPanelsOnlyAtWhitespaceAndFinishesBlank() {
        int w=320,h=180; int[] px=new int[w*h]; Arrays.fill(px,0xfffdfdfd);
        for(int y=20;y<140;y++)for(int x=0;x<w;x++)
            if((x>=25&&x<60)||(x>=100&&x<140)||(x>=180&&x<220)||(x>=260&&x<300))px[y*w+x]=0xff123456;
        int[] cuts=LocalImageAnimationPlan.revealCuts(px,w,h);
        assertEquals(4,cuts.length);
        for(int x:cuts) if(x<w)for(int y=0;y<h;y++)assertEquals(0xfffdfdfd,px[y*w+x]);
        assertEquals(0,LocalImageAnimationPlan.visibleWidth(cuts,w,0,120,1280));
        assertEquals(1280,LocalImageAnimationPlan.visibleWidth(cuts,w,85,120,1280));
        assertEquals(0,LocalImageAnimationPlan.visibleWidth(cuts,w,119,120,1280));
        assertEquals(1f,LocalImageAnimationPlan.scrollFraction(119,120),0.001f);
    }
    @Test public void denseArtworkIsNeverSplitToForceReveal() {
        int[] px=new int[320*180];Arrays.fill(px,0xff193c48);
        assertArrayEquals(new int[]{320},LocalImageAnimationPlan.revealCuts(px,320,180));
        assertEquals(4,LocalImageAnimationPlan.durationSeconds("भाई सुनो…",0));
        assertEquals(6,LocalImageAnimationPlan.durationSeconds("मूल पंक्ति",6));
        assertEquals(8,LocalImageAnimationPlan.durationSeconds(new String(new char[120]).replace('\0','x'),7));
    }
    @Test public void remainingModePreservesCompletedAndRedoArchivesWithoutChangingSources() throws Exception {
        JSONObject data=new JSONObject().put("generatedClips",new JSONArray().put(new JSONObject().put("sceneNumber",1).put("relativePath","artifacts/clips/a.mp4")))
            .put("generatedImages",new JSONArray().put(new JSONObject().put("sha256","source")))
            .put("googleFlowScenes",new JSONArray().put(new JSONObject().put("sceneNumber",1).put("state","COMPLETED"))
                .put(new JSONObject().put("sceneNumber",2).put("state","WAITING_USER").put("generationClickedAtMs",123)))
            .put("googleFlowStage","VIDEO_READY").put("googleFlowStageScene",2);
        LocalImageAnimationMode.prepare(data,true,false);
        assertEquals(1,data.getJSONArray("generatedClips").length());
        assertEquals("COMPLETED",data.getJSONArray("googleFlowScenes").getJSONObject(0).getString("state"));
        assertEquals(0,data.getJSONArray("googleFlowScenes").getJSONObject(1).getLong("generationClickedAtMs"));
        assertFalse(data.has("googleFlowStage"));
        data.put("finalExportedVideo",new JSONObject().put("relativePath","artifacts/final/old.mp4"));
        LocalImageAnimationMode.prepare(data,true,true);
        assertFalse(data.has("finalExportedVideo"));
        assertEquals("artifacts/final/old.mp4",data.getJSONArray("archivedFinalExports").getJSONObject(0).getString("relativePath"));
        assertEquals(0,data.getJSONArray("generatedClips").length());
        assertEquals("artifacts/clips/a.mp4",data.getJSONArray("googleFlowArchivedClips").getJSONObject(0).getString("relativePath"));
        assertEquals("source",data.getJSONArray("generatedImages").getJSONObject(0).getString("sha256"));
    }
    @Test public void localClipSaveVerifiesSilentLandscapeAndHashBeforeCommit() throws Exception {
        ProjectRepository repo=new ProjectRepository(temp.newFolder("projects"));
        String id="local-video-test";
        assertTrue(repo.saveProject(id,"Local","भाई सुनो…","voice.mp3","audio/mpeg",new byte[]{1,2,3}).ok);
        repo.updateWorkflowArtifacts(id,data -> data.put("googleFlowVideoMode",LocalImageAnimationPlan.MODE));
        File source=temp.newFile("source.jpg");
        Files.write(source.toPath(),new byte[]{5,6,7});
        String sha=ProjectRepository.computeSha256Hex(source);
        ArtifactVerifier v=new ArtifactVerifier(new ArtifactVerifier.MediaProbe(){
            public ArtifactVerifier.ImageProbeResult inspectImage(File f){return new ArtifactVerifier.ImageProbeResult(true,2048,1152,"image/jpeg","ok");}
            public ArtifactVerifier.VideoProbeResult inspectVideo(File f){return new ArtifactVerifier.VideoProbeResult(true,true,false,4000,1280,720,"video/mp4","ok");}
        });
        LocalImageClipService svc=new LocalImageClipService(repo,v,temp.newFolder("cache"),(src,out,sec)->Files.write(out.toPath(),new byte[]{8,9,10}));
        ArtifactVerifier.ArtifactCheckResult result=svc.renderAndSave(id,1,source,sha,4);
        assertTrue(result.verified);
        JSONObject entry=repo.loadWorkflowArtifacts(id).getJSONArray("generatedClips").getJSONObject(0);
        assertEquals("local_original_image",entry.getString("source"));
        assertEquals(InfographicLayerPlan.STYLE,entry.getString("animationStyle"));
        assertEquals(sha,entry.getString("sourceImageSha256"));
        assertEquals(result.sha256,entry.getString("sha256"));
        assertTrue(repo.resolveArtifactFile(id,entry.getString("relativePath")).isFile());
        assertEquals(sha,ProjectRepository.computeSha256Hex(source));
    }
}
