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
        String draftState="UNKNOWN";
        for(int i=0;i<6;i++) {
            draftState=driver.chatGptDraftState(draft);
            if("MATCH".equals(draftState)) break;
            if(i<5 && !pause(pollMs)) return failure("Cancelled while verifying typed draft.");
        }
        if(!"MATCH".equals(draftState)) return failure("Typed draft could not be verified ("+draftState+"). No Send attempted.");
        ActionOutcome screen=initial;
        UiElementInfo control=choose(driver,screen);
        // Try the visible arrow while the keyboard and composer are still in
        // their current layout. Hiding the IME can recompose or lose the editor.
        ActionOutcome sight=null;
        if(control==null) {
            sight=driver.findChatGptVisualSend(draft);
            if(verifiedVisual(sight)) control=sight.elements.get(0);
        }
        if(control==null) {
            // Back is permitted only when Android exposes a visible IME window.
            driver.dismissChatGptKeyboard(draft);
            for(int i=0;i<4;i++) {
                if(!pause(pollMs)) return failure("Cancelled.");
                screen=driver.inspectScreen("chatgpt");
                if(safe(screen)) {
                    control=choose(driver,screen);
                    if(control!=null) break;
                }
            }
            if(control==null && safe(screen)) {
                sight=driver.findChatGptVisualSend(draft);
                if(verifiedVisual(sight)) control=sight.elements.get(0);
            }
        }
        if(!safe(screen)||!"MATCH".equals(driver.chatGptDraftState(draft))) return failure("ChatGPT draft or screen changed.");
        if(control==null) return failure("No unique current Send button (label, memory or visual icon). "
            + (sight==null ? "" : sight.detail));
        ActionOutcome click;
        boolean semantic=ChatGptSendController.findSend(screen.elements)==control;
        boolean visual=verifiedVisual(sight) && sight.elements.get(0)==control;
        UiElementInfo learned=semantic ? control : null;
        // ACTION_CLICK on a Compose child/ancestor can report success without
        // delivering a real click to Send. Use the current small button bounds
        // (or independently recognized visual arrow) for a single real tap.
        // Never reuse saved coordinates or repeat an uncertain dispatch.
        if(visual || isSmallComposerControl(control,screen)) {
            if(Thread.currentThread().isInterrupted()) return failure("Cancelled before Send.");
            click=driver.tapAt((control.left+control.right)/2f,(control.top+control.bottom)/2f,"chatgpt");
        } else if(semantic) {
            click=ChatGptSendController.clickWithFallback(driver,screen,control);
        } else {
            return failure("Learned Send control has unsafe bounds.");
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

    private static boolean verifiedVisual(ActionOutcome sight) {
        return sight!=null && sight.ok && PKG.equals(sight.targetPackage)
            && sight.elements.size()==1 && ChatGptSendController.hasBounds(sight.elements.get(0));
    }

    private static boolean isSmallComposerControl(UiElementInfo control, ActionOutcome screen) {
        UiElementInfo editor=UiCheckHelper.findPromptInputField(screen.elements);
        if(!ChatGptSendController.hasBounds(control)||!ChatGptSendController.hasBounds(editor)) return false;
        int w=editor.right-editor.left;
        int size=Math.max(control.right-control.left, control.bottom-control.top);
        // Do not tap a broad parent or a historical control far from the editor.
        return size<=w/3 && control.bottom>=editor.top
            && control.top<=editor.bottom+w/3 && control.left>=editor.left+w/2;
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
