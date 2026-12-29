package com.jarvis.ai;

import java.util.List;
import com.jarvis.ai.AutomationDriver.UiElementInfo;
import com.jarvis.ai.AutomationDriver.ActionOutcome;

/**
 * V1542: an in-memory, fail-closed proof of one native Meta AI response across
 * overlapping viewports. No send, download, checkpoint mutation or raw prompt
 * logging. Losing the proof requires re-reading the exact outgoing prompt.
 */
final class MetaAiRecoveryEngineV2 {
    private static final int MAX_SCROLLS = 8;
    private final List<String> prompts;
    private final int index;
    private List<UiElementInfo> previous;
    private int start, end;
    private boolean endKnown;
    private int steps;
    private boolean invalid;
    private String status = "EXACT_PROMPT_ANCHORED";

    private MetaAiRecoveryEngineV2(List<String> prompts, int index, List<UiElementInfo> nodes,
                                  UiElementInfo anchor) {
        this.prompts = prompts;
        this.index = index;
        this.previous = nodes;
        this.start = anchor.bottom;
        int viewportEnd = viewportBottom(nodes);
        int boundary = MetaAiViewerControls.responseBoundaryBelow(nodes, prompts, anchor.bottom);
        this.end = boundary;
        this.endKnown = boundary < viewportEnd;
    }

    static MetaAiRecoveryEngineV2 begin(List<UiElementInfo> nodes, List<String> prompts, int index) {
        if (!validChat(nodes)) return null;
        UiElementInfo anchor = MetaAiViewerControls.exactCurrentTurnAnchor(nodes, prompts, index);
        if (anchor == null || anchor.metaAiMessageReadback == null
            || !anchor.metaAiMessageReadback.matchesExact(prompts.get(index))) return null;
        return new MetaAiRecoveryEngineV2(prompts, index, nodes, anchor);
    }

    interface Refresh { ActionOutcome inspect(); }

    static final class Result {
        final ActionOutcome screen;
        final UiElementInfo card;
        final boolean attempted;
        final String status;
        Result(ActionOutcome screen, UiElementInfo card, boolean attempted, String status) {
            this.screen=screen; this.card=card; this.attempted=attempted; this.status=status;
        }
    }

    static Result recover(AutomationDriver driver, ActionOutcome screen, List<String> prompts,
                          int index, Refresh refresh) {
        return recover(driver,screen,prompts,index,refresh,MAX_SCROLLS);
    }

    /** Reveal one overlapping viewport and let the caller re-check the fresh card/anchor. */
    static Result revealOne(AutomationDriver driver, ActionOutcome screen, List<String> prompts,
                            int index, Refresh refresh) {
        return recover(driver,screen,prompts,index,refresh,1);
    }

    private static Result recover(AutomationDriver driver, ActionOutcome screen, List<String> prompts,
                                  int index, Refresh refresh, int maxScrolls) {
        if (!validScreen(screen) || driver.isKeyboardVisible()) {
            return new Result(screen,null,false,"UNVERIFIED_CHAT");
        }
        MetaAiRecoveryEngineV2 proof = begin(screen.elements,prompts,index);
        if (proof == null) return new Result(screen,null,false,"NO_EXACT_ANCHOR");
        for (int i=0; i<maxScrolls && !Thread.currentThread().isInterrupted(); i++) {
            UiElementInfo card = proof.card();
            if (card != null) return new Result(screen,card,i>0,"RESPONSE_CARD_VERIFIED");
            if (proof.endKnown && proof.end <= viewportTop(screen.elements))
                return new Result(screen,null,i>0,"NEXT_TURN_BOUNDARY_REACHED");
            UiElementInfo container = MetaAiViewerControls.findConversationHistoryList(screen.elements);
            UiElementInfo reply = MetaAiViewerControls.chatComposer(screen.elements);
            if (driver.isKeyboardVisible() || !validScreen(screen))
                return new Result(screen,null,i>0,"CHAT_CHANGED");
            ActionOutcome moved = driver.scrollMetaAiContainerForward(container,reply);
            if (!moved.ok) {
                // Discard the old viewport proof on a failed gesture. A fresh
                // exact anchor can begin another recovery on Resume.
                ActionOutcome next = MetaAiForegroundRecovery.isTransientMissingWindow(moved)
                    ? refresh.inspect() : moved;
                return new Result(next,null,true,"SCROLL_FAILED:"+moved.code);
            }
            ActionOutcome next = refresh.inspect();
            if (!validScreen(next) || driver.isKeyboardVisible())
                return new Result(next,null,true,"CHAT_CHANGED");
            if (!proof.advance(next.elements))
                return new Result(next,null,true,proof.status);
            screen = next;
        }
        UiElementInfo card = proof.card();
        return new Result(screen,card,true,card!=null?"RESPONSE_CARD_VERIFIED":(maxScrolls==1?proof.status:"SCROLL_LIMIT_REACHED"));
    }

    /** Call only immediately after a bounded forward scroll in the same foreground chat. */
    boolean advance(List<UiElementInfo> nodes) {
        if (invalid || steps++ >= MAX_SCROLLS || !validChat(nodes) || !sameViewport(previous,nodes)) {
            status="CHAT_CHANGED"; invalid=true; return false;
        }
        if (sameFrame(previous,nodes)) { status="SCROLL_NO_MOVEMENT"; invalid=true; return false; }
        UiElementInfo anchor = MetaAiViewerControls.exactCurrentTurnAnchor(nodes,prompts,index);
        if (anchor != null && anchor.metaAiMessageReadback != null
            && anchor.metaAiMessageReadback.matchesExact(prompts.get(index))) {
            // A complete, independently verified outgoing prompt is a fresh proof.
            start=anchor.bottom;
            end=MetaAiViewerControls.responseBoundaryBelow(nodes,prompts,start);
            endKnown=end<viewportBottom(nodes);
            previous=nodes;
            status="EXACT_PROMPT_REANCHORED";
            return true;
        }
        int shift=overlapShift(previous,nodes);
        if (shift<=0) { status="VIEWPORT_OVERLAP_NOT_PROVEN"; invalid=true; return false; }

        // Both bounds belong to the previously proved turn, not the latest image.
        start-=shift;
        if (endKnown) end-=shift;
        else end=viewportBottom(nodes);
        int boundary=MetaAiViewerControls.responseBoundaryBelow(nodes,prompts,
            Math.max(start,viewportTop(nodes)));
        if (boundary<viewportBottom(nodes)) {
            end=Math.min(end,boundary);
            endKnown=true;
        }
        end=Math.min(end,viewportBottom(nodes));
        previous=nodes;
        status="RESPONSE_CONTINUITY_VERIFIED";
        return true;
    }

    UiElementInfo card() {
        if (invalid || end <= start) return null;
        int from=Math.max(start,viewportTop(previous));
        int to=Math.min(end,viewportBottom(previous));
        return MetaAiViewerControls.uniqueIdentifiedResponseCard(previous,from,to);
    }

    String status() { return status; }

    private int overlapShift(List<UiElementInfo> before,List<UiElementInfo> after) {
        int top=viewportTop(before), bottom=viewportBottom(before);
        int max=Math.min(650,(bottom-top)*52/100);
        int agreed=-1;
        for (UiElementInfo a:before) {
            if (!witness(a,top,bottom) || a.bottom<=start || (endKnown && a.top>=end)) continue;
            if(mediaWrapper(a) && (a.top<start || (endKnown && a.bottom>end)))continue;
            // Only response-region witnesses, or the outgoing exact prompt itself.
            if (countIdentity(before,a)!=1 || countIdentity(after,a)!=1) continue;
            for (UiElementInfo b:after) {
                if (!sameIdentity(a,b) || !witness(b,top,bottom)) continue;
                if (Math.abs(a.left-b.left)>32 || Math.abs(a.right-b.right)>32) continue;
                int dt=a.top-b.top, db=a.bottom-b.bottom;
                int shift;
                if (Math.abs(dt-db)<=24) shift=(dt+db)/2;
                else if (b.top<=top+24 && a.bottom<bottom-24 && b.bottom<bottom-24) shift=db;
                else if (a.bottom>=bottom-24 && a.top>top+24 && b.top>top+24) shift=dt;
                else continue;
                if (shift<12 || shift>max) continue;
                // A skipped viewport or a different turn can never be bridged by a
                // node that did not overlap the preceding viewport geometrically.
                if (a.bottom-shift<=top || a.top-shift>=bottom) continue;
                if (agreed>0 && Math.abs(agreed-shift)>32) return -1;
                agreed=shift;
            }
        }
        return agreed;
    }

    private static boolean witness(UiElementInfo node,int top,int bottom) {
        if (!MetaAiViewerControls.hasBounds(node) || !node.enabled || node.editable || node.scrollable
            || node.bottom<=top || node.top>=bottom) return false;
        // Complete native message fingerprints are strong witnesses. An already
        // response-qualified media wrapper can also bridge a clipped card over a
        // short continuous scroll, provided it occurs only once in both views.
        return (node.metaAiMessageReadback!=null && node.metaAiMessageReadback.length()>=40
            && !node.metaAiMessageReadback.hasActualEllipsis()) || mediaWrapper(node);
    }

    private static boolean mediaWrapper(UiElementInfo n) {
        return n!=null && n.clickable && n.viewId.toLowerCase(java.util.Locale.ROOT)
            .contains("conversation_media_item_") && n.right-n.left>=240;
    }

    private static boolean sameIdentity(UiElementInfo a, UiElementInfo b) {
        if(a==null||b==null||b.editable||b.scrollable||!b.enabled)return false;
        if(a.metaAiMessageReadback!=null && b.metaAiMessageReadback!=null
            && a.metaAiMessageReadback.sameIdentity(b.metaAiMessageReadback))return true;
        // Never match an arbitrary Image 1 label. Require the same real wrapper
        // and unique overlapping region in the preceding proven response.
        return mediaWrapper(a)&&mediaWrapper(b)&&a.viewId.equals(b.viewId);
    }

    private static int countIdentity(List<UiElementInfo> nodes,UiElementInfo key) {
        int count=0;
        for(UiElementInfo n:nodes) if(sameIdentity(key,n)) count++;
        return count;
    }

    private static boolean validScreen(ActionOutcome s) {
        return s!=null && s.ok && "com.facebook.stella".equals(s.targetPackage)
            && validChat(s.elements);
    }

    private static boolean validChat(List<UiElementInfo> nodes) {
        if(nodes==null || nodes.isEmpty()) return false;
        UiElementInfo list=MetaAiViewerControls.findConversationHistoryList(nodes);
        UiElementInfo reply=MetaAiViewerControls.chatComposer(nodes);
        return MetaAiViewerControls.hasBounds(list) && MetaAiViewerControls.hasBounds(reply)
            && !reply.metaAiComposerHasText && viewportBottom(nodes)-viewportTop(nodes)>=320
            && !MetaAiViewerControls.isViewer(nodes) && !MetaAiViewerControls.hasImageEditComposer(nodes)
            && !UiCheckHelper.containsLoginOrCaptcha(nodes)
            && !MetaAiSourcePolicy.isQuotaExhausted(nodes)
            && UiCheckHelper.detectBlockingErrorText(nodes).isEmpty()
            && !UiCheckHelper.isGenerationStillInProgress(nodes);
    }

    private static int viewportTop(List<UiElementInfo> nodes) {
        return MetaAiViewerControls.findConversationHistoryList(nodes).top;
    }

    private static int viewportBottom(List<UiElementInfo> nodes) {
        return Math.min(MetaAiViewerControls.findConversationHistoryList(nodes).bottom,
            MetaAiViewerControls.chatComposer(nodes).top);
    }

    private static boolean sameFrame(List<UiElementInfo> a,List<UiElementInfo> b) {
        if(a.size()!=b.size())return false;
        for(int i=0;i<a.size();i++){
            UiElementInfo x=a.get(i),y=b.get(i);
            if(!x.viewId.equals(y.viewId)||!x.className.equals(y.className)||!x.text.equals(y.text)
                ||!x.contentDesc.equals(y.contentDesc)||x.left!=y.left||x.right!=y.right
                ||x.top!=y.top||x.bottom!=y.bottom)return false;
            if((x.metaAiMessageReadback==null)!=(y.metaAiMessageReadback==null))return false;
            if(x.metaAiMessageReadback!=null&&!x.metaAiMessageReadback.viewportIdentity()
                .equals(y.metaAiMessageReadback.viewportIdentity()))return false;
        }
        return true;
    }

    private static boolean sameViewport(List<UiElementInfo> a,List<UiElementInfo> b) {
        UiElementInfo x=MetaAiViewerControls.findConversationHistoryList(a);
        UiElementInfo y=MetaAiViewerControls.findConversationHistoryList(b);
        return x.viewId.equals(y.viewId) && Math.abs(x.left-y.left)<=24
            && Math.abs(x.right-y.right)<=24 && Math.abs(viewportTop(a)-viewportTop(b))<=32
            && Math.abs(viewportBottom(a)-viewportBottom(b))<=32;
    }
}
