package com.jarvis.ai;

import org.junit.Test;
import static org.junit.Assert.*;
import java.lang.reflect.Proxy;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import com.jarvis.ai.AutomationDriver.ActionOutcome;

public class MetaAiV1547ForegroundRecoveryTest {
    private static final ActionOutcome MISSING=ActionOutcome.error(
        "TARGET_APP_UNAVAILABLE","Active target window is unavailable","");
    private static final ActionOutcome META=ActionOutcome.success("Fresh window","com.facebook.stella");
    private static final ActionOutcome OTHER=ActionOutcome.error(
        "TARGET_APP_UNAVAILABLE","Different foreground","com.jarvis.ai");

    private static AutomationDriver inspectOnly(AtomicInteger count,ActionOutcome... outcomes) {
        List<ActionOutcome> values=Arrays.asList(outcomes);
        return (AutomationDriver)Proxy.newProxyInstance(AutomationDriver.class.getClassLoader(),
            new Class<?>[]{AutomationDriver.class},(proxy,method,args)->{
                assertEquals("Read-only recovery must not launch, tap, scroll or change an app",
                    "inspectScreen",method.getName());
                assertEquals("meta_ai",args[0]);
                return values.get(Math.min(count.getAndIncrement(),values.size()-1));
            });
    }

    @Test public void missingRootIsReacquiredWithoutReplayingGesture() {
        AtomicInteger count=new AtomicInteger();
        assertSame(META,MetaAiForegroundRecovery.refresh(inspectOnly(count,MISSING,META),0));
        assertEquals(2,count.get());
    }

    @Test public void foreignForegroundCannotBeRetried() {
        AtomicInteger count=new AtomicInteger();
        assertSame(OTHER,MetaAiForegroundRecovery.refresh(inspectOnly(count,MISSING,OTHER,META),0));
        assertEquals(2,count.get());
        assertFalse(MetaAiForegroundRecovery.isTransientMissingWindow(OTHER));
    }

    @Test public void retryIsStrictlyBounded() {
        AtomicInteger count=new AtomicInteger();
        assertSame(MISSING,MetaAiForegroundRecovery.refresh(inspectOnly(count,MISSING),0));
        assertEquals(3,count.get());
    }

    @Test public void failedGestureTimeoutAndPermissionErrorsAreNotMissingWindow() {
        assertFalse(MetaAiForegroundRecovery.isTransientMissingWindow(
            ActionOutcome.error("TIMEOUT","Gesture result unknown","")));
        assertFalse(MetaAiForegroundRecovery.isTransientMissingWindow(
            ActionOutcome.error("SERVICE_DISCONNECTED","Permission changed","")));
        assertFalse(MetaAiForegroundRecovery.isTransientMissingWindow(META));
    }

    @Test public void alreadyVerifiedNativeWindowNeverNeedsRetry() {
        AtomicInteger count=new AtomicInteger();
        assertSame(META,MetaAiForegroundRecovery.refresh(inspectOnly(count,META),0));
        assertEquals(1,count.get());
    }

    private static org.json.JSONObject authorizedScene() throws Exception {
        return new org.json.JSONObject()
            .put("metaAiSendAttempt",new org.json.JSONObject()
                .put("sceneIndex",1).put("prompt","Scene 2 actual saved prompt").put("createdAtMs",1234L))
            .put("metaAiNativeRetryAuthorization",new org.json.JSONObject()
                .put("sceneIndex",1).put("attemptCreatedAtMs",1234L));
    }

    @Test public void explicitRetryIsBoundToCurrentScenePromptAndAttempt() throws Exception {
        org.json.JSONObject a=authorizedScene();
        assertTrue(MetaAiStepAutomation.matchesNativeRetryAuthorization(a,1,"Scene 2 actual saved prompt"));
        assertFalse(MetaAiStepAutomation.matchesNativeRetryAuthorization(a,0,"Scene 2 actual saved prompt"));
        assertFalse(MetaAiStepAutomation.matchesNativeRetryAuthorization(a,1,"Different scene prompt"));
        a.getJSONObject("metaAiSendAttempt").put("createdAtMs",1235L);
        assertFalse(MetaAiStepAutomation.matchesNativeRetryAuthorization(a,1,"Scene 2 actual saved prompt"));
    }

    @Test public void retryNeverOverridesConfirmedSubmissionOrPendingDownload() throws Exception {
        org.json.JSONObject a=authorizedScene();
        a.put("metaAiPendingPromptIndex",1);
        assertFalse(MetaAiStepAutomation.matchesNativeRetryAuthorization(a,1,"Scene 2 actual saved prompt"));
        a.remove("metaAiPendingPromptIndex");
        a.put("metaAiPendingDownload",new org.json.JSONObject());
        assertFalse(MetaAiStepAutomation.matchesNativeRetryAuthorization(a,1,"Scene 2 actual saved prompt"));
    }

    @Test public void retryRequiresExplicitAuthorizationAndCannotSurviveConsumption() throws Exception {
        org.json.JSONObject a=authorizedScene();
        a.remove("metaAiNativeRetryAuthorization");
        assertFalse(MetaAiStepAutomation.matchesNativeRetryAuthorization(a,1,"Scene 2 actual saved prompt"));
        a=authorizedScene();
        a.remove("metaAiSendAttempt");
        assertFalse(MetaAiStepAutomation.matchesNativeRetryAuthorization(a,1,"Scene 2 actual saved prompt"));
    }
}
