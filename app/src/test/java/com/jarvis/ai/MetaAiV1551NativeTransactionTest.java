package com.jarvis.ai;

import static org.junit.Assert.*;
import com.jarvis.ai.AutomationDriver.UiElementInfo;
import java.util.Arrays;
import java.util.List;
import org.json.JSONObject;
import org.junit.Test;

/** Native editor identity and conservative send-transaction regression coverage. */
public class MetaAiV1551NativeTransactionTest {
    private static UiElementInfo editor(String id, boolean focused, boolean hasDraft) {
        return new UiElementInfo(id,"android.widget.EditText","","","",
            true,true,false,true,40,1700,1030,1980,false,null,false,false,"",
            hasDraft ? MetaAiMessageReadback.capture("a different scene draft with unique content",null) : null,
            hasDraft,focused);
    }

    private static UiElementInfo label(String label,int l,int t,int r,int b) {
        return new UiElementInfo("","android.widget.TextView","",label,"",
            false,false,false,true,l,t,r,b);
    }

    @Test public void focusedHomeEditorWithExactToolbarSurvivesMissingAccessibilityHint() {
        UiElementInfo field=editor("",true,false);
        List<UiElementInfo> nodes=Arrays.asList(label("Meta AI",120,90,300,150),
            field,label("Instant",550,1990,690,2030));
        assertSame(field,MetaAiViewerControls.chatComposer(nodes));
        assertEquals("HOME",MetaAiViewerControls.nativeComposerIdentity(nodes,field));
    }

    @Test public void unlabelledUnfocusedFieldRequiresAdditionalEvidence() {
        UiElementInfo field=editor("",false,false);
        List<UiElementInfo> nodes=Arrays.asList(label("Meta AI",120,90,300,150),
            field,label("Instant",550,1990,690,2030));
        assertEquals("",MetaAiViewerControls.nativeComposerIdentity(nodes,field));
        assertSame(field,MetaAiViewerControls.anonymousEmptyNativeEditor(nodes));
    }

    @Test public void neverTreatSearchOrOtherDraftAsEmptyOcrCandidate() {
        UiElementInfo search=editor("search_field",true,false);
        UiElementInfo draft=editor("",true,true);
        UiElementInfo empty=editor("",true,false);
        assertNull(MetaAiViewerControls.anonymousEmptyNativeEditor(Arrays.asList(search)));
        assertNull(MetaAiViewerControls.anonymousEmptyNativeEditor(Arrays.asList(draft)));
        assertNull(MetaAiViewerControls.anonymousEmptyNativeEditor(Arrays.asList(empty,search)));
    }

    @Test public void releaseReservationOnlyForExactPreparedScene() throws Exception {
        String prompt="Show a distinct second-scene illustration with four parts.";
        JSONObject attempt=new JSONObject().put("sceneIndex",1).put("prompt",prompt).put("dispatchState","PREPARED");
        assertTrue(MetaAiStepAutomation.isPreparedNativeSend(attempt,1,prompt));
        assertFalse(MetaAiStepAutomation.isPreparedNativeSend(attempt,0,prompt));
        assertFalse(MetaAiStepAutomation.isPreparedNativeSend(attempt,1,"Different scene."));
        attempt.put("dispatchState","GESTURE_COMPLETED");
        assertFalse(MetaAiStepAutomation.isPreparedNativeSend(attempt,1,prompt));
        attempt.remove("dispatchState");
        assertFalse(MetaAiStepAutomation.isPreparedNativeSend(attempt,1,prompt));
    }
}
