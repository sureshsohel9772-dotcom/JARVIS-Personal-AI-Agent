package com.jarvis.ai;

import org.json.JSONArray;
import org.json.JSONObject;
import org.json.JSONException;

/** Explicit opt-in for local animation; completed media never deleted. */
final class LocalImageAnimationMode {
    private LocalImageAnimationMode(){}
    static void prepare(JSONObject data,boolean local,boolean redoAll)throws JSONException{
        if(!local&&redoAll)throw new JSONException("Invalid mode");
        data.put("googleFlowVideoMode",local?LocalImageAnimationPlan.MODE:"GOOGLE_FLOW");
        if(redoAll) {
            JSONArray clips=data.optJSONArray("generatedClips");
            JSONArray archive=data.optJSONArray("googleFlowArchivedClips");
            if(archive==null)archive=new JSONArray();
            if(clips!=null) for(int i=0;i<clips.length();i++){
                JSONObject prior=clips.optJSONObject(i);
                if(prior!=null)archive.put(new JSONObject(prior.toString()).put("archivedAtMs",System.currentTimeMillis()));
            }
            data.put("googleFlowArchivedClips",archive);
            data.put("generatedClips",new JSONArray());
            JSONObject oldFinal=data.optJSONObject("finalExportedVideo");
            if(oldFinal!=null){
                JSONArray finals=data.optJSONArray("archivedFinalExports");
                if(finals==null)finals=new JSONArray();
                finals.put(new JSONObject(oldFinal.toString()).put("archivedAtMs",System.currentTimeMillis()));
                data.put("archivedFinalExports",finals);
                data.remove("finalExportedVideo");
            }
            data.remove("googleFlowScenes");
            data.remove("googleFlowLastImportedScene");
            data.remove("googleFlowLastImportedAtMs");
            data.put("googleFlowCurrentScene",1);
        } else {
            JSONArray rows=data.optJSONArray("googleFlowScenes");
            if(rows!=null)for(int i=0;i<rows.length();i++){
                JSONObject row=rows.optJSONObject(i);
                if(row==null)continue;
                String state=row.optString("state","");
                if("COMPLETED".equals(state)||"SKIPPED".equals(state))continue;
                row.put("state","PENDING");row.put("generationClickedAtMs",0L);
                row.put("lastErrorCode","");row.put("lastErrorDetail","");
            }
        }
        for(String key:new String[]{"googleFlowStage","googleFlowStageScene","googleFlowDownloadBaseline",
            "googleFlowGenerationRequestedAtMs","googleFlowGenerationProjectTitle","googleFlowGenerationProjectTitleScene",
            "googleFlowActiveProjectTitle","googleFlowActiveProjectTitleScene","googleFlowSelectionEvidence",
            "googleFlowPickerImageScene","googleFlowPickerImageUri","googleFlowPickerImageName","googleFlowCheckpoint",
            "googleFlowHighDemandRetryScene","googleFlowHighDemandRetryCount","googleFlowHighDemandRetryDueAtMs",
            "googleFlowHighDemandRetryActionAtMs"})data.remove(key);
        data.put("googleFlowCurrentState","PENDING"); data.put("googleFlowLastError","");
    }
}
