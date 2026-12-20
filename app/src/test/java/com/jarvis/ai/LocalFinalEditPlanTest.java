package com.jarvis.ai;

import org.junit.Test;
import org.junit.Rule;
import org.junit.rules.TemporaryFolder;
import org.json.*;
import java.io.*;
import java.nio.file.Files;
import java.util.*;
import static org.junit.Assert.*;

public class LocalFinalEditPlanTest {
    @Rule public TemporaryFolder temp=new TemporaryFolder();
    @Test public void exactTextAndTimeline(){
        List<String> scripts=Arrays.asList("भाई सुनो…","अगर मैं तुम्हें बताऊँ कि सिर्फ 1 से 3 लाख रुपये लगाकर ऐसा बिजनेस शुरू कर सकते हो जिसमें हर महीने 50 हजार से 1 लाख तक की कमाई हो जाए…");
        LocalFinalEditPlan p=LocalFinalEditPlan.create(scripts,Arrays.asList(4000L,8000L),18000);
        assertEquals(0,p.scenes.get(0).start);assertEquals(p.scenes.get(0).end,p.scenes.get(1).start);
        assertEquals(18000,p.scenes.get(1).end);assertEquals(0,p.cues.get(0).start);
        StringBuilder text=new StringBuilder();long pos=0;
        for(LocalFinalEditPlan.Cue c:p.cues){assertEquals(pos,c.start);pos=c.end;if(text.length()>0)text.append(' ');text.append(c.text);}
        assertEquals(18000,pos);assertEquals(String.join(" ",scripts),text.toString());
        assertNull(p.cueAt(18000));
    }
    @Test public void oldStepEightMigratesWithoutChangingKey()throws Exception{
        JSONObject json=new JSONObject().put("stepKey","VN_EDITOR_HANDOFF").put("label","VN Editor Handoff")
            .put("requiresUserConfirmation",true).put("targetApp","vn_editor").put("status","WAITING_USER");
        TaskModels.TaskStepRecord step=TaskModels.TaskStepRecord.fromJson(json);
        assertEquals("VN_EDITOR_HANDOFF",step.stepKey);assertEquals("JARVIS Automatic Video Editing",step.label);
        assertEquals("",step.targetApp);assertFalse(step.requiresUserConfirmation);
        assertEquals(TaskModels.StepStatus.WAITING_USER,step.status);
    }
    @Test public void verifiedFinalIsCommittedOnceAndOriginalAudioUnchanged()throws Exception{
        ProjectRepository repo=new ProjectRepository(temp.newFolder("projects"));
        String id="local-final-test",script="भाई सुनो…";
        assertTrue(repo.saveProject(id,"Test",script,"voice.mp3","audio/mpeg",new byte[]{1,2,3}).ok);
        File clip=repo.saveArtifactFromStream(id,"clips","scene.mp4",new ByteArrayInputStream(new byte[]{5,6,7}));
        String clipSha=ProjectRepository.computeSha256Hex(clip);
        assertTrue(repo.updateWorkflowArtifacts(id,a->{
            a.put("sceneCount",1);a.put("scenes",new JSONArray().put(new JSONObject().put("sceneNumber",1).put("scriptExcerpt",script)));
            a.put("generatedClips",new JSONArray().put(new JSONObject().put("sceneNumber",1).put("relativePath","artifacts/clips/scene.mp4").put("sha256",clipSha)));
        }));
        ArtifactVerifier v=new ArtifactVerifier(new ArtifactVerifier.MediaProbe(){
            public ArtifactVerifier.ImageProbeResult inspectImage(File f){return null;}
            public ArtifactVerifier.VideoProbeResult inspectVideo(File f){
                boolean source=f.getName().equals("scene.mp4");
                return new ArtifactVerifier.VideoProbeResult(true,true,!source,4000L,source?1280:1920,source?720:1080,"video/mp4","ok");
            }
        });
        int[] calls={0};
        LocalFinalVideoService svc=new LocalFinalVideoService(repo,v,new LocalFinalVideoService.Exporter(){
            public LocalFinalVideoService.AudioInfo inspect(File f){return new LocalFinalVideoService.AudioInfo(4000,44100,1);}
            public void export(List<File> files,File audio,LocalFinalVideoService.AudioInfo info,LocalFinalEditPlan plan,
                File output,LocalFinalVideoService.Cancellation c,LocalFinalVideoService.Progress p)throws Exception{
                calls[0]++;assertEquals(clipSha,ProjectRepository.computeSha256Hex(files.get(0)));
                Files.write(output.toPath(),new byte[]{9,8,7});
            }
        },temp.newFolder("cache"));
        String audioSha=repo.verifyProjectAudio(id).actualSha256;
        assertTrue(svc.render(id,()->false,p->{}).verified);
        assertTrue(svc.render(id,()->false,p->{}).verified);
        assertEquals(1,calls[0]);assertEquals(audioSha,repo.verifyProjectAudio(id).actualSha256);
        JSONObject meta=repo.loadWorkflowArtifacts(id).getJSONObject("finalExportedVideo");
        assertEquals(LocalFinalVideoService.SOURCE,meta.getString("source"));
        assertEquals(audioSha,meta.getString("originalVoiceOverSha256"));
        assertEquals("EXACT_SCRIPT",meta.getString("subtitleText"));
    }
    @Test public void rejectsWrongAspectAndMissingAudio()throws Exception{
        File f=temp.newFile("portrait.mp4");Files.write(f.toPath(),new byte[]{1,2,3});
        ArtifactVerifier v=new ArtifactVerifier(new ArtifactVerifier.MediaProbe(){
            public ArtifactVerifier.ImageProbeResult inspectImage(File src){return null;}
            public ArtifactVerifier.VideoProbeResult inspectVideo(File src){return new ArtifactVerifier.VideoProbeResult(true,true,false,4000,720,1280,"video/mp4","bad");}
        });
        try{LocalFinalVideoService.verify(v,f,ProjectRepository.computeSha256Hex(f),4000);fail();}catch(IOException expected){}
    }
}
