package com.jarvis.ai;

import org.junit.Test;
import static org.junit.Assert.*;

public class WhatsAppResumeOpenPolicyTest {
    @Test public void editorCannotBeAcceptedAsChatEvenWithBadge() {
        assertFalse(WhatsAppResumeOpenPolicy.mayAcceptChat(true,true,true));
        assertFalse(WhatsAppResumeOpenPolicy.mayAcceptChat(true,false,false));
        assertTrue(WhatsAppResumeOpenPolicy.mayAcceptChat(true,false,true));
    }
    @Test public void editorRecoveryIsScopedAndBounded() {
        assertTrue(WhatsAppResumeOpenPolicy.mayProbeEditor(true,true,true,false,false));
        assertFalse(WhatsAppResumeOpenPolicy.mayProbeEditor(false,true,true,false,false));
        assertFalse(WhatsAppResumeOpenPolicy.mayProbeEditor(true,false,true,false,false));
        assertFalse(WhatsAppResumeOpenPolicy.mayProbeEditor(true,true,false,false,false));
        assertFalse(WhatsAppResumeOpenPolicy.mayProbeEditor(true,true,true,true,false));
        assertFalse(WhatsAppResumeOpenPolicy.mayProbeEditor(true,true,true,false,true));
    }
    @Test public void neverOpenAnotherChatAfterEditorReturn() {
        assertTrue(WhatsAppResumeOpenPolicy.mayOpenHome(false,false,false,false));
        assertFalse(WhatsAppResumeOpenPolicy.mayOpenHome(false,false,true,false));
        assertFalse(WhatsAppResumeOpenPolicy.mayOpenHome(true,false,false,false));
        assertFalse(WhatsAppResumeOpenPolicy.mayOpenHome(false,true,false,false));
        assertFalse(WhatsAppResumeOpenPolicy.mayOpenHome(false,false,false,true));
    }
    @Test public void closeRequiresEveryFreshIdentityAndArtworkGuard() {
        assertTrue(WhatsAppResumeOpenPolicy.mayClose(true,true,true,true,true,true,true,true));
        for (int missing=0; missing<8; missing++) {
            boolean[] a={true,true,true,true,true,true,true,true};
            a[missing]=false;
            assertFalse(WhatsAppResumeOpenPolicy.mayClose(a[0],a[1],a[2],a[3],a[4],a[5],a[6],a[7]));
        }
    }
}
