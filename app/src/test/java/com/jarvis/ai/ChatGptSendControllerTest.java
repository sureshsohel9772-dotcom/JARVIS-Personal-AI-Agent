package com.jarvis.ai;

import com.jarvis.ai.AutomationDriver.ActionOutcome;
import com.jarvis.ai.AutomationDriver.UiElementInfo;
import java.util.Arrays;
import java.util.List;
import org.junit.Test;
import static org.junit.Assert.*;

public class ChatGptSendControllerTest {
    private static final String PKG = "com.openai.chatgpt";
    private static final UiElementInfo COMPOSER = new UiElementInfo("input", "EditText",
        "Prompt", "", "", true, true, false, true, 20, 1200, 960, 1450);

    private static UiElementInfo button(String label, boolean enabled, int left, int top) {
        return new UiElementInfo("generic", "Button", label, "", "",
            true, false, false, enabled, left, top, left + 80, top + 80);
    }

    private static ActionOutcome screen(String pkg, UiElementInfo... buttons) {
        java.util.ArrayList<UiElementInfo> nodes = new java.util.ArrayList<>();
        nodes.add(COMPOSER);
        nodes.addAll(Arrays.asList(buttons));
        return ActionOutcome.inspection("screen", pkg, nodes);
    }

    @Test public void picksExplicitEnabledComposerSendNotVoiceOrShare() {
        UiElementInfo send = button("Send message", true, 940, 1430);
        assertSame(send, ChatGptSendController.findSend(screen(PKG,
            button("Send message", true, 940, 200),
            button("Voice", true, 850, 1430),
            button("Share", true, 700, 1430), send).elements));
        assertNull(ChatGptSendController.findSend(screen(PKG,
            button("Send", false, 940, 1430), button("Create", true, 850, 1430)).elements));
        assertNull(ChatGptSendController.findSend(screen(PKG, send,
            button("Send", true, 850, 1410)).elements));
    }

    @Test public void expandedComposerSendOutsideTextViewportIsAccepted() {
        UiElementInfo clippedEditor = new UiElementInfo("input", "EditText",
            "Prompt", "", "", true, true, false, true, 60, 710, 160, 850);
        UiElementInfo send = button("Send Message", true, 940, 1334);
        assertSame(send, ChatGptSendController.findSend(Arrays.asList(clippedEditor, send,
            button("Dictation", true, 830, 1334))));
    }

    @Test public void nestedSendLabelAndClickableParentAreOneControl() {
        UiElementInfo icon = new UiElementInfo("", "View", "Send message", "", "",
            false, false, false, true, 955, 1445, 990, 1480);
        UiElementInfo parent = button("Send message", true, 940, 1430);
        assertSame(parent, ChatGptSendController.findSend(screen(PKG, icon, parent).elements));
    }

    @Test public void repeatedLabelUsesFreshComposerBoundsNotGlobalSelector() {
        FakeDriver driver = new FakeDriver();
        ActionOutcome before = screen(PKG, button("Send", true, 940, 200),
            button("Send", true, 940, 1430));
        driver.fresh = screen(PKG, button("Send", true, 940, 200),
            button("Send", true, 940, 1450));
        assertTrue(ChatGptSendController.clickWithFallback(driver, before,
            ChatGptSendController.findSend(before.elements)).ok);
        assertNull(driver.clickedDesc);
        assertEquals(1, driver.taps);
        assertEquals(1490f, driver.y, 0f);
    }

    @Test public void failedClickUsesFreshBoundsAndPreciseLabel() {
        FakeDriver driver = new FakeDriver();
        ActionOutcome before = screen(PKG, button("Send prompt", true, 850, 1410));
        driver.fresh = screen(PKG, button("Send prompt", true, 940, 1430));
        assertTrue(ChatGptSendController.clickWithFallback(driver, before,
            ChatGptSendController.findSend(before.elements)).ok);
        assertEquals("", driver.clickedId);
        assertEquals("Send prompt", driver.clickedDesc);
        assertEquals(1, driver.taps);
        assertEquals(980f, driver.x, 0f);
        assertEquals(1470f, driver.y, 0f);
    }

    @Test public void neverTapsAfterTargetChangeDisabledButtonOrTimeout() {
        ActionOutcome before = screen(PKG, button("Send", true, 940, 1430));
        UiElementInfo send = ChatGptSendController.findSend(before.elements);
        FakeDriver driver = new FakeDriver();
        driver.fresh = screen("com.android.chrome", send);
        assertFalse(ChatGptSendController.clickWithFallback(driver, before, send).ok);
        driver.fresh = screen(PKG, button("Send", false, 940, 1430));
        assertFalse(ChatGptSendController.clickWithFallback(driver, before, send).ok);
        driver.fresh = before;
        driver.clickResult = ActionOutcome.error("TIMEOUT", "uncertain", PKG);
        assertFalse(ChatGptSendController.clickWithFallback(driver, before, send).ok);
        assertEquals(0, driver.taps);
    }

    @Test public void generationStartedAfterClickFailureDoesNotSendTwice() {
        ActionOutcome before = screen(PKG, button("Send", true, 940, 1430));
        FakeDriver driver = new FakeDriver();
        driver.fresh = screen(PKG, button("Stop generating", true, 940, 1430));
        assertTrue(ChatGptSendController.clickWithFallback(driver, before,
            ChatGptSendController.findSend(before.elements)).ok);
        assertEquals(0, driver.taps);
    }

    private static final class FakeDriver implements AutomationDriver {
        ActionOutcome fresh;
        ActionOutcome clickResult = ActionOutcome.error("ACTION_FAILED", "failed", PKG);
        int taps;
        float x, y;
        String clickedId, clickedDesc;
        public boolean isAccessibilityRegistered() { return true; }
        public boolean isAccessibilityConnected() { return true; }
        public boolean launchApp(String alias) { return true; }
        public boolean launchUrl(String url, String alias) { return true; }
        public ActionOutcome waitForForeground(String alias, long timeout) { return fresh; }
        public ActionOutcome inspectScreen(String alias) { return fresh; }
        public ActionOutcome setText(String id, String desc, String text, String input, String alias) {
            return ActionOutcome.success("typed", PKG);
        }
        public ActionOutcome click(String id, String desc, String text, String alias) {
            clickedId = id; clickedDesc = desc; return clickResult;
        }
        public ActionOutcome tapAt(float x, float y, String alias) {
            taps++; this.x = x; this.y = y; return ActionOutcome.success("tapped", PKG);
        }
        public ActionOutcome scroll(String direction, String alias) { return fresh; }
        public ActionOutcome swipe(String direction, String alias) { return fresh; }
        public ActionOutcome goBack(String alias) { return fresh; }
        public ActionOutcome captureVisibleResponse(String alias) { return fresh; }
        public String getVerifiedPackage(String alias) { return PKG; }
    }
}
