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

    @Test public void systemUiRootIsReadOnlyRetriedAndNeverAcceptedAsTarget() {
        ActionOutcome system=ActionOutcome.error("TARGET_APP_UNAVAILABLE","System UI active","com.android.systemui");
        AtomicInteger count=new AtomicInteger();
        assertSame(META,MetaAiForegroundRecovery.refresh(inspectOnly(count,system,META),0));
        assertEquals(2,count.get());
        count.set(0);
        assertSame(system,MetaAiForegroundRecovery.refresh(inspectOnly(count,system),0));
        assertEquals(3,count.get());
        count.set(0);
        assertSame(OTHER,MetaAiForegroundRecovery.refresh(inspectOnly(count,system,OTHER,META),0));
        assertEquals(2,count.get());
    }

    private static final List<String> PROMPTS=Arrays.asList(
        "Create a clean landscape editorial infographic of a forest clearing",
        "Create a clean landscape editorial infographic of an interview and business deal");
    private static AutomationDriver.UiElementInfo field(String hint,String draft) {
        return new AutomationDriver.UiElementInfo("composer","android.widget.EditText","",draft,hint,
            true,true,false,true,40,1175,1040,1429);
    }

    @Test public void freshHomeRequiresExplicitConsentAndNoOtherDraft() {
        List<AutomationDriver.UiElementInfo> home=Arrays.asList(field("Ask Meta AI…",""));
        assertEquals("EMPTY_HOME_REQUIRES_FRESH_AUTHORIZATION",MetaAiStepAutomation.nativeRetryComposerBlock(home,PROMPTS,1,false));
        assertEquals("",MetaAiStepAutomation.nativeRetryComposerBlock(home,PROMPTS,1,true));
        assertEquals("DIFFERENT_OR_UNVERIFIED_DRAFT",MetaAiStepAutomation.nativeRetryComposerBlock(
            Arrays.asList(field("Ask Meta AI…","Different existing draft")),PROMPTS,1,true));
    }

    @Test public void homeWithMediaOrActiveGenerationIsNotAResetTarget() {
        AutomationDriver.UiElementInfo media=new AutomationDriver.UiElementInfo(
            "generated_image","android.widget.ImageView","Generated image","","",true,false,false,true,40,400,1040,900);
        assertEquals("HOME_HAS_EXISTING_TURN_OR_MEDIA",MetaAiStepAutomation.nativeRetryComposerBlock(
            Arrays.asList(field("Ask Meta AI…",""),media),PROMPTS,1,true));
        AutomationDriver.UiElementInfo generating=new AutomationDriver.UiElementInfo(
            "stop_button","android.widget.Button","Stop generating","","",true,false,false,true,920,1200,1010,1300);
        assertEquals("GENERATION_ACTIVE",MetaAiStepAutomation.nativeRetryComposerBlock(
            Arrays.asList(field("Ask Meta AI…",""),generating),PROMPTS,1,true));
    }

    @Test public void replyStillWorksForLegacyAuthorizationButUnknownFieldDoesNot() {
        assertEquals("",MetaAiStepAutomation.nativeRetryComposerBlock(
            Arrays.asList(field("Reply…","")),PROMPTS,1,false));
        assertFalse(MetaAiStepAutomation.nativeRetryComposerBlock(
            Arrays.asList(field("Write something","")),PROMPTS,1,true).isEmpty());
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
