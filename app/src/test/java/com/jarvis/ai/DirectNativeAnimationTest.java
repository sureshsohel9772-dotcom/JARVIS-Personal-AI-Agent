package com.jarvis.ai;

import static org.junit.Assert.*;
import java.util.Arrays;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

public class DirectNativeAnimationTest {
    private ProjectRepository.YouTubeProject project(){
        return new ProjectRepository.YouTubeProject("test","Video","पहला सीन\nदूसरा सीन","voice.wav",
            "audio/wav","voice.wav",100,"a".repeat(64),"",1);
    }
    private JSONObject inputs() throws Exception {
        return new JSONObject().put("sceneCount",2)
            .put("scenes",new JSONArray()
                .put(new JSONObject().put("sceneNumber",1).put("scriptExcerpt","पहला सीन"))
                .put(new JSONObject().put("sceneNumber",2).put("scriptExcerpt","दूसरा सीन")))
            .put("generatedImages",new JSONArray()
                .put(new JSONObject().put("sceneNumber",1).put("sha256","b".repeat(64)))
                .put(new JSONObject().put("sceneNumber",2).put("sha256","c".repeat(64))));
    }
    @Test public void sourceSignatureNeedsNoClipsAndIgnoresLegacyClipChanges() throws Exception {
        JSONObject data=inputs();
        String sig=LocalFinalVideoService.nativeSignature(project(),data,Sample4PagePlan.MODE);
        assertEquals(64,sig.length());
        data.put("generatedClips",new JSONArray().put(new JSONObject().put("sha256","old")));
        assertEquals(sig,LocalFinalVideoService.nativeSignature(project(),data,Sample4PagePlan.MODE));
        assertEquals(sig,LocalFinalVideoService.outputSignature(project(),data,
            new JSONObject().put("inputRoute",LocalFinalVideoService.NATIVE_ROUTE).put("renderMode",Sample4PagePlan.MODE)));
        data.getJSONArray("generatedImages").getJSONObject(0).put("sha256","d".repeat(64));
        assertNotEquals(sig,LocalFinalVideoService.nativeSignature(project(),data,Sample4PagePlan.MODE));
    }
    @Test public void invalidImageOrderMissingSceneAndChangedScriptAreRejected() throws Exception {
        JSONObject data=inputs();
        data.getJSONArray("generatedImages").getJSONObject(0).put("sceneNumber",2);
        assertEquals("",LocalFinalVideoService.nativeSignature(project(),data,Sample4PagePlan.MODE));
        data=inputs();data.getJSONArray("scenes").getJSONObject(0).put("scriptExcerpt","Bad script");
        assertEquals("",LocalFinalVideoService.nativeSignature(project(),data,Sample4PagePlan.MODE));
        data=inputs();data.getJSONArray("generatedImages").remove(1);
        assertEquals("",LocalFinalVideoService.nativeSignature(project(),data,Sample4PagePlan.MODE));
    }
    @Test public void nativeTimelineUsesNarrationNotArbitraryClipDurations(){
        LocalFinalEditPlan plan=LocalFinalEditPlan.createNative(Arrays.asList("हाँ","यह है लंबा दूसरा सीन"),9000,null);
        assertEquals(0L,plan.scenes.get(0).start);
        assertEquals(9000L,plan.scenes.get(1).end);
        assertEquals(plan.scenes.get(0).end,plan.scenes.get(1).start);
        for(LocalFinalEditPlan.Scene s:plan.scenes){
            assertEquals(s.end-s.start,s.source);
            assertEquals(1f,s.speed(),0f);
        }
    }
    @Test public void savedFlowStepMigratesToInternalWithoutLosingProgress() throws Exception {
        TaskModels.TaskStepRecord old=TaskModels.TaskStepRecord.fromJson(new JSONObject()
            .put("stepKey","GOOGLE_FLOW_VIDEO_GENERATION").put("label","Google Flow Video Generation")
            .put("targetApp","google_flow").put("requiresUserConfirmation",true).put("status","WAITING_USER"));
        assertEquals("GOOGLE_FLOW_VIDEO_GENERATION",old.stepKey);
        assertEquals("",old.targetApp);
        assertFalse(old.requiresUserConfirmation);
        assertTrue(old.label.contains("Internal"));
        TaskModels.TaskStepRecord fresh=YouTubeWorkflowPlanner.createYouTubeProductionSteps().get(6);
        assertEquals(old.stepKey,fresh.stepKey);
        assertEquals("",fresh.targetApp);
        assertFalse(fresh.requiresUserConfirmation);
    }
}
