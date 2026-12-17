package com.jarvis.ai;

import com.jarvis.ai.AutomationDriver.ActionOutcome;
import com.jarvis.ai.AutomationDriver.UiElementInfo;

/** Recover from a changing ChatGPT composer; never repeat a successful/uncertain tap. */
final class AdaptiveChatGptSend {
    static final String ACTION = "chatgpt.send";
    private static final String PKG = "com.openai.chatgpt";
    private AdaptiveChatGptSend() {}

    static ActionOutcome send(AutomationDriver driver, ActionOutcome initial, String draft, long pollMs) {
        if (!safe(initial)) return failure("ChatGPT screen not ready.");
        if (!"MATCH".equals(driver.chatGptDraftState(draft))) return failure("Typed draft could not be verified.");
        ActionOutcome screen=initial;
        UiElementInfo control=choose(driver,screen);
        if(control==null) {
            // Back is permitted only when Android exposes a visible IME window;
            // never navigate out of a chat merely because a label is missing.
            driver.dismissChatGptKeyboard(draft);
            for(int i=0;i<4;i++) {
                if(!pause(pollMs)) return failure("Cancelled.");
                screen=driver.inspectScreen("chatgpt");
                if(safe(screen)) {
                    control=choose(driver,screen);
                    if(control!=null) break;
                }
            }
        }
        if(!safe(screen)||!"MATCH".equals(driver.chatGptDraftState(draft))) return failure("ChatGPT draft or screen changed.");
        ActionOutcome click;
        UiElementInfo learned=control;
        boolean semantic=control!=null && ChatGptSendController.findSend(screen.elements)==control;
        if(control!=null) {
            if(semantic) click=ChatGptSendController.clickWithFallback(driver,screen,control);
            else click=driver.tapAt((control.left+control.right)/2f,(control.top+control.bottom)/2f,"chatgpt");
        } else {
            // Last resort: Android screenshot of this approved app, constrained to
            // the toolbar, with the cyan circular upward-arrow shape confirmed.
            ActionOutcome sight=driver.findChatGptVisualSend(draft);
            if(!sight.ok||!PKG.equals(sight.targetPackage)||sight.elements.size()!=1)
                return failure("No unique current Send button (label, memory or visual icon).");
            control=sight.elements.get(0);
            if(!ChatGptSendController.hasBounds(control)||!"MATCH".equals(driver.chatGptDraftState(draft)))
                return failure("Visual Send or draft changed.");
            click=driver.tapAt((control.left+control.right)/2f,(control.top+control.bottom)/2f,"chatgpt");
            learned=null; // Never store pixel coordinates as a selector.
        }
        if(!click.ok) return click;
        for(int i=0;i<7;i++) {
            if(!pause(pollMs)) return failure("Cancelled after click; Send outcome uncertain.");
            ActionOutcome after=driver.inspectScreen("chatgpt");
            String state=driver.chatGptDraftState(draft);
            if(after.ok && PKG.equals(after.targetPackage)
                && ("EMPTY".equals(state) || (!"MATCH".equals(state)
                    && UiCheckHelper.isGenerationStillInProgress(after.elements)))) {
                if(learned!=null && semantic) driver.rememberVerifiedControl(PKG,ACTION,learned);
                return ActionOutcome.success("Send verified: draft cleared or generation began.",PKG);
            }
            if("OTHER".equals(state)) return failure("Draft changed unexpectedly; not sending again.");
        }
        return failure("Send dispatched but draft did not clear; not repeating an uncertain send.");
    }

    private static UiElementInfo choose(AutomationDriver driver, ActionOutcome screen) {
        UiElementInfo explicit=ChatGptSendController.findSend(screen.elements);
        if(explicit!=null) return explicit;
        UiElementInfo remembered=UiActionMemory.find(driver.readVerifiedControl(PKG,ACTION),screen.elements);
        UiElementInfo composer=UiCheckHelper.findPromptInputField(screen.elements);
        // A learned control must still lie at/below the current editor.
        if(remembered!=null && ChatGptSendController.hasBounds(composer)
            && remembered.bottom>=composer.top) return remembered;
        return null;
    }

    private static boolean safe(ActionOutcome s) {
        return s!=null&&s.ok&&PKG.equals(s.targetPackage)
            &&!UiCheckHelper.containsLoginOrCaptcha(s.elements)
            &&UiCheckHelper.detectBlockingErrorText(s.elements).isEmpty()
            &&!UiCheckHelper.isGenerationStillInProgress(s.elements);
    }

    private static boolean pause(long ms) {
        if(Thread.currentThread().isInterrupted()) return false;
        try { if(ms>0) Thread.sleep(Math.max(200,Math.min(700,ms))); return true; }
        catch(InterruptedException e){Thread.currentThread().interrupt();return false;}
    }

    private static ActionOutcome failure(String message) {
        return ActionOutcome.error("SEND_BUTTON_NOT_CONFIRMED",message,PKG);
    }
}
