package com.jarvis.ai;

import java.util.Collections;
import org.junit.Test;
import static org.junit.Assert.*;

public class WorkflowMediaPermissionGateTest {
    private TaskModels.TaskSnapshot snapshot(String id, TaskModels.TaskState state,
                                             String reason, TaskModels.ProductionStepType type) {
        TaskModels.TaskStepRecord step = new TaskModels.TaskStepRecord(
            0,type.name(),"Media",false,"meta_ai",TaskModels.StepStatus.PENDING,"",0,2,0L,0L);
        TaskModels.TaskRecord task = new TaskModels.TaskRecord(
            id,"Production","YOUTUBE_PRODUCTION","test",state,0,55,"","",0,reason,"",
            Collections.singletonList(step),Collections.emptyList(),0L,0L);
        return new TaskModels.TaskSnapshot(task,Collections.emptyList(),Collections.emptyList());
    }

    @Test public void onlyExactMediaPermissionWaitIsEligible() {
        assertEquals("a:META_AI_IMAGE_GENERATION", WorkflowMediaPermissionGate.keyFor(
            snapshot("a",TaskModels.TaskState.WAITING_USER,"MEDIA_PERMISSION_REQUIRED",
                TaskModels.ProductionStepType.META_AI_IMAGE_GENERATION)));
        assertEquals("", WorkflowMediaPermissionGate.keyFor(
            snapshot("a",TaskModels.TaskState.RUNNING,"MEDIA_PERMISSION_REQUIRED",
                TaskModels.ProductionStepType.META_AI_IMAGE_GENERATION)));
        assertEquals("", WorkflowMediaPermissionGate.keyFor(
            snapshot("a",TaskModels.TaskState.WAITING_USER,"LOGIN_OR_CAPTCHA_REQUIRED",
                TaskModels.ProductionStepType.META_AI_IMAGE_GENERATION)));
    }

    @Test public void requestIsConsumedOnceAndNotRepeatedOnDenial() {
        WorkflowMediaPermissionGate gate = new WorkflowMediaPermissionGate();
        String key = "a:META_AI_IMAGE_GENERATION";
        assertTrue(gate.begin(key));
        assertFalse(gate.begin(key));
        assertFalse(gate.consume("different task"));
        assertTrue(gate.consume(key));
        assertFalse(gate.consume(key));
        assertFalse(gate.begin(key));
        assertTrue(gate.begin("a:GOOGLE_FLOW_VIDEO_GENERATION"));
        gate.clearPending();
        assertFalse(gate.consume("a:GOOGLE_FLOW_VIDEO_GENERATION"));
        assertTrue(gate.begin("b:META_AI_IMAGE_GENERATION"));
    }
}
