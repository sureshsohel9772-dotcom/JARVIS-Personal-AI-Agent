package com.jarvis.ai;

import com.jarvis.ai.AutomationDriver.ActionOutcome;
import com.jarvis.ai.AutomationDriver.UiElementInfo;
import java.util.Arrays;
import org.junit.Test;
import static org.junit.Assert.*;

public class AdaptiveChatGptSendTest {
    private static final String PKG="com.openai.chatgpt";
    private static final UiElementInfo EDITOR=new UiElementInfo("input","EditText","Prompt","","",
        true,true,false,true,40,700,1000,1280);
    private static final UiElementInfo SEND=new UiElementInfo("com.openai.chatgpt:id/send_button","View",
        "Send Message","","",true,false,false,true,940,1334,1020,1414);
    private static final UiElementInfo VISUAL=new UiElementInfo("","VisualSendIcon","Verified visual Send","","",
        true,false,false,true,940,1334,1020,1414);
    private static ActionOutcome screen(UiElementInfo... nodes) {
        java.util.ArrayList<UiElementInfo> elements=new java.util.ArrayList<>();
        elements.add(EDITOR); elements.addAll(Arrays.asList(nodes));
        return ActionOutcome.inspection("screen",PKG,elements);
    }

    @Test public void memoryUsesNewLiveBoundsNotSavedCoordinates() {
        String memory=UiActionMemory.encode(SEND);
        UiElementInfo moved=new UiElementInfo(SEND.viewId,"View","","","",
            true,false,false,true,900,1700,980,1780);
        assertSame(moved,UiActionMemory.find(memory,Arrays.asList(moved)));
        assertFalse(memory.contains("1334"));
        UiElementInfo duplicate=new UiElementInfo(SEND.viewId,"View","","","",
            true,false,false,true,200,1700,280,1780);
        assertNull(UiActionMemory.find(memory,Arrays.asList(moved,duplicate)));
    }

    @Test public void keyboardRecoveryLearnsOnlyVerifiedSuccessfulSend() {
        Fake driver=new Fake(); driver.afterKeyboard=screen(SEND);
        assertTrue(AdaptiveChatGptSend.send(driver,screen(),"draft",0).ok);
        assertEquals(1,driver.hides);assertEquals(0,driver.clicks);assertEquals(1,driver.taps);
        assertEquals(1,driver.remembered);
    }

    @Test public void visualFallbackTapsFreshIconAndVerifiesDraftCleared() {
        Fake driver=new Fake();
        driver.visual=ActionOutcome.inspection("visual",PKG,Arrays.asList(VISUAL));
        assertTrue(AdaptiveChatGptSend.send(driver,screen(),"draft",0).ok);
        assertEquals(1,driver.taps);assertEquals(980f,driver.x,0f);assertEquals(0,driver.hides);
        assertEquals(0,driver.clicks);assertEquals(0,driver.remembered);
    }

    @Test public void visibleSendUsesSinglePhysicalTapWithKeyboardStillOpen() {
        Fake driver=new Fake();
        assertTrue(AdaptiveChatGptSend.send(driver,screen(SEND),"draft",0).ok);
        assertEquals(0,driver.hides);assertEquals(0,driver.clicks);assertEquals(1,driver.taps);
        assertEquals(980f,driver.x,0f);assertEquals(1,driver.remembered);
    }

    @Test public void uncertainClickIsNotRepeatedOrLearned() {
        Fake driver=new Fake();driver.clearAfterClick=false;
        assertFalse(AdaptiveChatGptSend.send(driver,screen(SEND),"draft",0).ok);
        assertEquals(0,driver.clicks);assertEquals(1,driver.taps);assertEquals(0,driver.remembered);
    }

    @Test public void transientDraftReadFailureRechecksBeforeSingleSend() {
        Fake driver=new Fake(); driver.transientDraftReads=2;
        assertTrue(AdaptiveChatGptSend.send(driver,screen(SEND),"draft",0).ok);
        assertEquals(1,driver.taps);assertEquals(0,driver.clicks);
    }

    @Test public void wrongDraftDoesNotTapOrHideKeyboard() {
        Fake driver=new Fake();driver.draftState="OTHER";
        assertFalse(AdaptiveChatGptSend.send(driver,screen(SEND),"draft",0).ok);
        assertEquals(0,driver.hides);assertEquals(0,driver.clicks);assertEquals(0,driver.taps);
    }

    private static int iconPixel(int x,int y,int cx,int cy, boolean arrow) {
        int dx=x-cx,dy=y-cy;
        if(dx*dx+dy*dy>40*40) return 0xffffffff;
        if(arrow && ((Math.abs(dx)<=3&&dy>=-17&&dy<=18)
            ||(dy>=-18&&dy<=-4&&Math.abs(Math.abs(dx)-(dy+18))<=3))) return 0xffffffff;
        return 0xff00aceb;
    }

    @Test public void detectsOnlyCyanUpArrowInsideFreshToolbar() {
        ChatGptSendIconDetector.Bounds b=ChatGptSendIconDetector.find(
            (x,y)->iconPixel(x,y,980,1374,true),1080,1600,860,1260,1080,1480);
        assertNotNull(b);assertEquals(980,(b.left+b.right)/2,3);
        assertNull(ChatGptSendIconDetector.find((x,y)->iconPixel(x,y,980,1374,false),
            1080,1600,860,1260,1080,1480));
        assertNull(ChatGptSendIconDetector.find((x,y)->iconPixel(x,y,980,1000,true),
            1080,1600,860,1260,1080,1480));
    }

    private static class Fake implements AutomationDriver {
        String draftState="MATCH"; int transientDraftReads=0;
        boolean clearAfterClick=true;
        int hides,clicks,taps,remembered;float x;
        ActionOutcome afterKeyboard=screen();
        ActionOutcome visual=ActionOutcome.error("NO_ICON","none",PKG);
        public boolean supportsAdaptiveUiActions(){return true;}
        public String chatGptDraftState(String expected){if(transientDraftReads>0){transientDraftReads--;return "UNKNOWN";}return draftState;}
        public ActionOutcome dismissChatGptKeyboard(String expected){hides++;return ActionOutcome.success("hidden",PKG);}
        public ActionOutcome findChatGptVisualSend(String expected){return visual;}
        public void rememberVerifiedControl(String pkg,String action,UiElementInfo node){remembered++;}
        public boolean isAccessibilityRegistered(){return true;}
        public boolean isAccessibilityConnected(){return true;}
        public boolean launchApp(String alias){return true;}
        public boolean launchUrl(String url,String alias){return true;}
        public ActionOutcome waitForForeground(String alias,long timeout){return afterKeyboard;}
        public ActionOutcome inspectScreen(String alias){return afterKeyboard;}
        public ActionOutcome setText(String id,String desc,String text,String input,String alias){return ActionOutcome.success("typed",PKG);}
        public ActionOutcome click(String id,String desc,String text,String alias){clicks++;if(clearAfterClick)draftState="EMPTY";return ActionOutcome.success("clicked",PKG);}
        public ActionOutcome tapAt(float x,float y,String alias){taps++;this.x=x;if(clearAfterClick)draftState="EMPTY";return ActionOutcome.success("tapped",PKG);}
        public ActionOutcome scroll(String direction,String alias){return afterKeyboard;}
        public ActionOutcome swipe(String direction,String alias){return afterKeyboard;}
        public ActionOutcome goBack(String alias){return afterKeyboard;}
        public ActionOutcome captureVisibleResponse(String alias){return afterKeyboard;}
        public String getVerifiedPackage(String alias){return PKG;}
    }
}
