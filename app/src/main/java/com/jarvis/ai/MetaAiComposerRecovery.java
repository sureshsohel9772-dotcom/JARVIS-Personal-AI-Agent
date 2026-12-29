package com.jarvis.ai;

import com.jarvis.ai.AutomationDriver.ActionOutcome;
import com.jarvis.ai.AutomationDriver.UiElementInfo;

/** Post-download handoff. Only a fresh verified native viewer can receive Close/Back.
 * Temporarily unavailable roots (including recorder Settings overlays) are observed,
 * never clicked or dismissed. A successful close is never blindly repeated. */
final class MetaAiComposerRecovery {
    private static final String META="com.facebook.stella";
    private MetaAiComposerRecovery() {}

    static boolean verifiedScreen(ActionOutcome s) {
        return s!=null && s.ok && META.equals(s.targetPackage)
            && !UiCheckHelper.containsLoginOrCaptcha(s.elements)
            && !MetaAiSourcePolicy.isQuotaExhausted(s.elements)
            && UiCheckHelper.detectBlockingErrorText(s.elements).isEmpty();
    }

    private static boolean retryObservation(ActionOutcome s) {
        return s!=null && !s.ok && "TARGET_APP_UNAVAILABLE".equals(s.code)
            && (MetaAiForegroundRecovery.isRecoverableRootPackage(s.targetPackage)
                || "com.android.settings".equals(s.targetPackage));
    }

    private static boolean pause(long interval) {
        if(Thread.currentThread().isInterrupted()) return false;
        if(interval>0L) try {Thread.sleep(Math.min(650L,Math.max(250L,interval)));}
        catch(InterruptedException e){Thread.currentThread().interrupt();return false;}
        return true;
    }

    private static ActionOutcome failure(ActionOutcome s,String detail) {
        String pkg=s==null?"":s.targetPackage;
        String code=s==null?"NO_SCREEN":s.code;
        return ActionOutcome.error("META_AI_RETURN_TO_PROMPT_COMPOSER",detail+" | window="+code+" | package="+pkg,pkg);
    }

    static ActionOutcome recover(AutomationDriver driver,long interval) {
        boolean transitionDispatched=false;
        int actionAttempts=0;
        ActionOutcome last=null;
        // Bounded even when the service temporarily reports Settings/SystemUI.
        // No launch, no gesture on a different app, no cached foreground identity.
        for(int poll=0;poll<12 && !Thread.currentThread().isInterrupted();poll++) {
            if(poll>0 && !pause(interval)) break;
            last=driver.inspectScreen("meta_ai");
            if(!verifiedScreen(last)) {
                if(retryObservation(last)) continue;
                return failure(last,"Native target not verified; no Close/Back");
            }
            if(MetaAiViewerControls.chatComposer(last.elements)!=null
                && !MetaAiViewerControls.isViewer(last.elements)) return last;
            if(!MetaAiViewerControls.isViewer(last.elements)) continue;
            if(transitionDispatched) continue;
            if(actionAttempts>=2) break;
            UiElementInfo close=MetaAiViewerControls.viewerClose(last.elements);
            if(close==null) {
                ActionOutcome visual=driver.findMetaAiVisualClose();
                if(visual!=null && visual.ok && META.equals(visual.targetPackage)
                    && visual.elements.size()==1) {
                    UiElementInfo candidate=visual.elements.get(0);
                    if("MetaAiVisualClose".equals(candidate.className) && MetaAiViewerControls.hasBounds(candidate)
                        && candidate.enabled) close=candidate;
                }
                // The visual probe may outlive the window. Check again before any
                // navigation. In particular never issue a Back against Settings.
                last=driver.inspectScreen("meta_ai");
                if(!verifiedScreen(last)) {
                    if(retryObservation(last)) continue;
                    return failure(last,"Native viewer changed during Close search");
                }
                if(!MetaAiViewerControls.isViewer(last.elements)) {
                    if(MetaAiViewerControls.chatComposer(last.elements)!=null) return last;
                    continue;
                }
                UiElementInfo semantic=MetaAiViewerControls.viewerClose(last.elements);
                if(semantic!=null) close=semantic;
            }
            if(Thread.currentThread().isInterrupted()) break;
            actionAttempts++;
            ActionOutcome action=close!=null
                ? driver.tapAt((close.left+close.right)/2f,(close.top+close.bottom)/2f,"meta_ai")
                : driver.goBack("meta_ai");
            if(action!=null && action.ok && META.equals(action.targetPackage)) {
                transitionDispatched=true;
            } else if(!retryObservation(action)) {
                // An ambiguous dispatch may have succeeded. Observe only rather
                // than sending another Back into the conversation.
                transitionDispatched=true;
            }
            if(action!=null && !action.ok && !retryObservation(action)) last=action;
        }
        return failure(last,"Verified previous image preserved; native composer not yet visible");
    }
}
