package com.jarvis.ai;
import org.junit.Test;
import static org.junit.Assert.*;
public class WhatsAppCloneSceneAssistTest {
    @Test public void onlyNewExactVerifiedDraftCanAutoSend(){
        assertTrue(WhatsAppCloneSceneAssist.shouldAutoSend(true,true,true,true,false,false));
        assertFalse(WhatsAppCloneSceneAssist.shouldAutoSend(false,true,true,true,false,false));
        assertFalse(WhatsAppCloneSceneAssist.shouldAutoSend(true,false,true,true,false,false));
        assertFalse(WhatsAppCloneSceneAssist.shouldAutoSend(true,true,false,true,false,false));
        assertFalse(WhatsAppCloneSceneAssist.shouldAutoSend(true,true,true,false,false,false));
        assertFalse(WhatsAppCloneSceneAssist.shouldAutoSend(true,true,true,true,true,false));
        assertFalse(WhatsAppCloneSceneAssist.shouldAutoSend(true,true,true,true,false,true));
    }
    @Test public void knownSendNeverForwardOrGenericClickable(){
        assertTrue(WhatsAppCloneSceneAssist.isSendControl("com.whatsapp:id/send","Send"));
        assertFalse(WhatsAppCloneSceneAssist.isSendControl("com.whatsapp:id/send","Forward"));
        assertFalse(WhatsAppCloneSceneAssist.isSendControl("com.whatsapp:id/forward","Send"));
        assertFalse(WhatsAppCloneSceneAssist.isSendControl(null,"Send"));
    }
    @Test public void quotaWarningStopsNoRetry(){
        assertTrue(WhatsAppCloneSceneAssist.isQuotaNotice("Upgrade to create more images"));
        assertTrue(WhatsAppCloneSceneAssist.isQuotaNotice("You reached your limit. Wait until tomorrow."));
        assertTrue(WhatsAppCloneSceneAssist.isQuotaNotice("media generation की limit खत्म हो गई है"));
        assertFalse(WhatsAppCloneSceneAssist.isQuotaNotice("Create a white infographic."));
    }
}
