package com.jarvis.ai;

import android.graphics.Rect;
import android.graphics.Bitmap;
import java.util.ArrayList;
import java.util.List;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.accessibility.AccessibilityNodeInfo;
import java.util.ArrayDeque;
import java.util.Locale;
import org.json.JSONObject;

/**
 * User-authorized remaining scenes in the already user-selected official Meta AI chat.
 * No chat-list traversal, app/profile switching, background sending, or retries.
 * Unverified badge => draft only; automatic artwork selection requires a matching new prompt and two live frames.
 */
final class WhatsAppCloneSceneAssist {
    private static volatile boolean running, cancelled;
    private static volatile JSONObject latest=report("NOT_RUN",0,"No scene assistance started.");
    private static final String ATTEMPT_KEY="whatsappCloneAutoSendScene";
    private WhatsAppCloneSceneAssist(){}
    static boolean isRunning(){return running;}
    static synchronized void cancel(){cancelled=true;if(running)WhatsAppCloneVisualSaver.cancel();}
    static JSONObject result(){return latest;}
    static synchronized boolean start(JarvisAccessibilityService service,String projectId,int scene,String prompt,Runnable finished){
        if(running||WhatsAppCloneVisualSaver.isRunning()||service==null||scene<=0||prompt==null||prompt.isEmpty())return false;
        running=true;cancelled=false;
        latest=report("WAITING_CHAT",scene,"45 seconds: open only the official Meta AI chat in Clone WhatsApp. The automatic workflow stays inside that chat.");
        Thread t=new Thread(()->{
            try{runBatch(service,projectId,scene,prompt);}
            catch(InterruptedException e){Thread.currentThread().interrupt();latest=report("STOPPED",scene,"Stopped. Check the draft or existing sent prompt before continuing.");}
            catch(RuntimeException e){latest=report("ASSIST_FAILED",scene,"Stopped without retry. Check chat/draft, then use manual Save if needed.");}
            finally{running=false;if(finished!=null)finished.run();}
        },"jarvis-clone-scene-assist");
        t.setDaemon(true);t.start();return true;
    }
    static boolean canAct(JarvisAccessibilityService service,String projectId,int scene){
        return running&&!cancelled&&WhatsAppCloneVisualSaver.isPendingCloneScene(service,projectId,scene);
    }
    private static void runBatch(JarvisAccessibilityService service,String projectId,int scene,String prompt)throws InterruptedException{
        JarvisAgentRuntime rt=JarvisAgentRuntime.getInstance(service);
        boolean anyVerified=false;
        try{
            while(canAct(service,projectId,scene)){
                WhatsAppCloneChatVision.Candidate[] saved={null};
                execute(service,projectId,scene,prompt,saved);
                if(saved[0]==null)return;
                anyVerified=true;
                if(cancelled)return;
                MetaAiStepAutomation.ClonePrompt next=MetaAiStepAutomation.prepareClonePrompt(rt.getProjectRepository(),new ArtifactVerifier(),projectId);
                if(!next.ok()){
                    latest=report(next.total==scene?"ALL_IMAGES_VERIFIED":"NEXT_SCENE_UNAVAILABLE",scene,
                        next.total==scene?"All images verified. Continuing JARVIS native animation.":next.error);
                    return;
                }
                if(next.scene!=scene+1||!canAct(service,projectId,next.scene)){
                    latest=report("NEXT_SCENE_CHANGED",scene,"Verified scene saved. No additional prompt sent.");return;
                }
                Thread.sleep(950);
                if(!service.returnFromCloneVerifiedViewer(projectId,next.scene,saved[0])){
                    latest=report("RETURN_CHAT_NOT_VERIFIED",scene,"Image saved and verified; unable to safely return from the same viewer. Open official chat and restart.");return;
                }
                scene=next.scene;prompt=next.prompt;
                latest=report("NEXT_SCENE",scene,"Previous image verified; preparing next prompt in the same Meta AI chat.");
                Thread.sleep(600);
            }
        }finally{
            if(anyVerified&&!cancelled)rt.getTaskEngine().recheckWaitingStep("WhatsApp automatic verified images updated.");
        }
    }

    private static void execute(JarvisAccessibilityService service,String projectId,int scene,String prompt,
                                WhatsAppCloneChatVision.Candidate[] saved)throws InterruptedException {
        long deadline=SystemClock.elapsedRealtime()+45000;
        int window=-1;
        boolean filled=false;
        while(canAct(service,projectId,scene)&&SystemClock.elapsedRealtime()<deadline){
            try(Chat c=inspect(service,prompt)){
                if(c!=null){
                    if(c.limit){latest=report("GENERATION_LIMIT",scene,"A visible Meta AI quota warning was found. No prompt sent. Stop until the limit resets.");return;}
                    if(c.count>0){latest=report("PROMPT_ALREADY_VISIBLE",scene,"The exact current prompt is already visible in the chat. No duplicate send. Open its new image and use Auto Save.");return;}
                    if(c.composer!=null&&!c.ambiguous){
                        window=c.window;
                        if(!c.empty()){
                            if(!c.exact(prompt)){latest=report("DRAFT_NOT_EMPTY",scene,"Existing text was not changed. Clear or review it yourself. "+c.emptyDiagnostics());return;}
                            // Existing identical draft was not created by this
                            // session; never auto-send it.
                            break;
                        }
                        if(!canAct(service,projectId,scene)){stop(scene);return;}
                        // Re-check the real empty state (including the mic for
                        // placeholder-only clones), not a stale composer flag.
                        Thread.sleep(400);
                        Bundle args=new Bundle();args.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,prompt);
                        boolean changed=false;
                        try(Chat fresh=inspect(service,prompt)){
                            if(fresh!=null&&fresh.window==window&&!fresh.ambiguous&&!fresh.limit&&fresh.count==0
                                &&fresh.empty()&&canAct(service,projectId,scene)&&sameForeground(service,window)
                                &&fresh.composer.refresh()&&fresh.empty()){
                                changed=fresh.composer.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT,args);
                            }
                        }
                        if(!changed){
                            latest=report("COMPOSER_FILL_FAILED",scene,"Input action not accepted. Use Copy next prompt; no send performed.");return;
                        }
                        filled=true;break;
                    }
                }
            }
            Thread.sleep(500);
        }
        if(!canAct(service,projectId,scene)){stop(scene);return;}
        if(window<0){latest=report("CHAT_NOT_VERIFIED",scene,"No unique Meta AI header and editable composer found. No action performed.");return;}
        Thread.sleep(450);
        boolean autoAttempt=false;
        try(Chat c=inspect(service,prompt)){
            if(c==null||c.window!=window||c.ambiguous||!c.exact(prompt)){
                latest=report("DRAFT_NOT_VERIFIED",scene,"Exact current prompt not verified in the same chat. No auto-send. Review manually.");return;
            }
            if(c.limit){latest=report("GENERATION_LIMIT",scene,"Quota warning visible. No send performed.");return;}
            if(c.count>0){latest=report("PROMPT_ALREADY_VISIBLE",scene,"Current prompt already visible. No duplicate send.");return;}
            boolean verifiedBadge=c.badge||visualBadge(service,window);
            if(shouldAutoSend(filled,verifiedBadge,c.exact(prompt),c.send!=null,c.limit,c.count>0)&&canAct(service,projectId,scene)){
                // Reserve at most one automated send for this scene before
                // clicking, even if the process dies or the UI returns false.
                JarvisAgentRuntime rt=JarvisAgentRuntime.getInstance(service);
                final boolean[] reserved={false};
                boolean reservationSaved=rt.getProjectRepository().updateWorkflowArtifacts(projectId,a->{
                    if(a.optInt(ATTEMPT_KEY,0)==scene)return;
                    if(!MetaAiSourcePolicy.isClone(a))return;
                    org.json.JSONArray images=a.optJSONArray("generatedImages");
                    if((images==null?0:images.length())!=scene-1)return;
                    a.put(ATTEMPT_KEY,scene);reserved[0]=true;
                });
                if(reservationSaved&&reserved[0]){
                    // Re-resolve the same verified chat after the disk write.
                    try(Chat fresh=inspect(service,prompt)){
                        if(fresh!=null&&fresh.window==window&&(fresh.badge||visualBadge(service,window))&&!fresh.ambiguous&&!fresh.limit
                            &&fresh.count==0&&fresh.exact(prompt)&&fresh.send!=null&&canAct(service,projectId,scene)){
                            autoAttempt=true;
                            boolean tapped=sameForeground(service,window)&&fresh.send.refresh()
                                &&fresh.composer.refresh()&&fresh.exact(prompt)
                                &&fresh.safeSend()
                                &&fresh.send.performAction(AccessibilityNodeInfo.ACTION_CLICK);
                            latest=report(tapped?"SEND_ATTEMPTED":"SEND_NOT_CONFIRMED",scene,
                                "At most one Send action attempted. Check the chat; never send twice. Open only the new current-scene image.");
                        }
                    }
                }
            }
        }
        if(!autoAttempt)latest=report("DRAFT_READY_USER_SEND",scene,"Exact prompt filled/verified. Official badge or safe Send not available (or previous attempt recorded). Review and send once yourself; then open only its new unsaved image.");
        // Require a NEW exact outgoing prompt visible and a cleared composer.
        // We never infer a send merely from an empty composer or an old image.
        deadline=SystemClock.elapsedRealtime()+120000;
        boolean outgoing=false;
        long missingSince=0;
        while(canAct(service,projectId,scene)&&SystemClock.elapsedRealtime()<deadline){
            try(Chat c=inspect(service,prompt)){
                if(c!=null){
                    if(c.window!=window){latest=report("CHAT_CHANGED",scene,"Chat window changed. No further action.");return;}
                    missingSince=0;
                    if(c.limit){latest=report("GENERATION_LIMIT",scene,"Meta AI quota warning. No retry and no source switch.");return;}
                    if(!outgoing&&c.count>0&&c.empty()&&!c.ambiguous){
                        outgoing=true;
                        latest=report("WAITING_NEW_IMAGE",scene,"Submitted prompt confirmed. Waiting for a new landscape image below this prompt.");
                    }
                    // An outgoing prompt must still be visible in this viewport.
                    // Old or unrelated artwork elsewhere is never selected.
                    if(outgoing&&c.count>0&&c.empty()&&!c.ambiguous&&c.promptBottom>0){
                        WhatsAppCloneChatVision.Candidate candidate=tryOpenArtwork(service,projectId,scene,prompt,c);
                        if(candidate!=null){
                            latest=report("VERIFYING_NEW_IMAGE",scene,"New artwork opened; matching it to the chat image before Download.");
                            if(!delegateAutomaticSave(service,projectId,scene,candidate)){
                                latest=report("AUTO_SAVE_UNAVAILABLE",scene,"No download performed. Check the selected image manually.");return;
                            }
                            long saveDeadline=SystemClock.elapsedRealtime()+71000;
                            while(!cancelled&&WhatsAppCloneVisualSaver.isRunning()&&SystemClock.elapsedRealtime()<saveDeadline)Thread.sleep(400);
                            JSONObject result=WhatsAppCloneVisualSaver.result();
                            if(!cancelled&&!WhatsAppCloneVisualSaver.isRunning()&&result.optInt("scene")==scene&&"VERIFIED".equals(result.optString("status"))){
                                saved[0]=candidate;
                                latest=report("SCENE_VERIFIED",scene,"Scene "+scene+" downloaded, matched and SHA-256 verified.");
                            }else{
                                if(WhatsAppCloneVisualSaver.isRunning())WhatsAppCloneVisualSaver.cancel();
                                latest=report("AUTO_SAVE_STOPPED",scene,result.optString("detail","Check Gallery before retrying."));
                            }
                            return;
                        }
                    }
                } else if(outgoing && WhatsAppCloneAccessProbe.visibleWhatsAppViewerCandidateWindow(service)>=0){
                    if(!canAct(service,projectId,scene)){stop(scene);return;}
                    // User selected fullscreen image; existing visual saver
                    // will independently verify the toolbar, artwork and file.
                    boolean started=delegateSave(service,projectId,scene);
                    latest=report(started?"VISUAL_SAVE_STARTED":"VISUAL_SAVE_UNAVAILABLE",scene,
                        started?"New image selected by user; checking Visual Save result will show download and SHA-256 verification.":"Save could not start; use existing manual Auto Save.");
                    return;
                } else {
                    if(missingSince==0)missingSince=SystemClock.elapsedRealtime();
                    if(SystemClock.elapsedRealtime()-missingSince>5000){
                        latest=report("CHAT_LEFT",scene,"Verified chat no longer visible. Stopped without further action; check the current scene manually.");return;
                    }
                }
            }
            Thread.sleep(550);
        }
        if(!canAct(service,projectId,scene)){stop(scene);return;}
        latest=report(outgoing?"NEW_IMAGE_NOT_OPENED":"SUBMISSION_NOT_VERIFIED",scene,
            outgoing?"Open the correct new image and use Auto Save. No other image was selected.":"Exact outgoing prompt could not be verified. Do not resend blindly. If already generated, use Auto Save.");
    }
    static boolean sameForeground(JarvisAccessibilityService service,int window){
        AccessibilityNodeInfo root=WhatsAppCloneAccessProbe.activeWhatsAppRoot(service);
        if(root==null)return false;
        try{return root.getWindowId()==window;}
        finally{JarvisAccessibilityService.safeRecycle(root);}
    }
    private static synchronized boolean delegateSave(JarvisAccessibilityService service,String projectId,int scene){
        return canAct(service,projectId,scene)&&service.startCloneVisualSaveFromAssist(projectId,scene);
    }
    private static boolean visualBadge(JarvisAccessibilityService service,int window){
        Bitmap b=service.captureCloneChatScreen(window);
        if(b==null)return false;
        try{return WhatsAppCloneChatVision.badge(b);}finally{b.recycle();}
    }
    private static WhatsAppCloneChatVision.Candidate tryOpenArtwork(JarvisAccessibilityService service,String projectId,
            int scene,String prompt,Chat c)throws InterruptedException{
        Bitmap b=c.takeScreen();
        if(b==null)b=service.captureCloneChatScreen(c.window);
        if(b==null)return null;
        WhatsAppCloneChatVision.Candidate first;
        try{
            if(!c.badge&&!WhatsAppCloneChatVision.badge(b))return null;
            first=WhatsAppCloneChatVision.find(b,c.promptBottom,c.composerTop(),c.images);
        }finally{b.recycle();}
        if(first==null)return null;
        Thread.sleep(500);
        try(Chat fresh=inspect(service,prompt)){
            if(fresh==null||fresh.window!=c.window||fresh.count==0||!fresh.empty()||fresh.ambiguous||fresh.limit)return null;
            Bitmap second=fresh.takeScreen();
            if(second==null)second=service.captureCloneChatScreen(c.window);
            if(second==null)return null;
            WhatsAppCloneChatVision.Candidate chosen;int w=second.getWidth(),h=second.getHeight();
            long captured=SystemClock.elapsedRealtime();
            try{
                if(!fresh.badge&&!WhatsAppCloneChatVision.badge(second))return null;
                chosen=WhatsAppCloneChatVision.find(second,fresh.promptBottom,fresh.composerTop(),fresh.images);
            }finally{second.recycle();}
            if(!first.stable(chosen)||!canAct(service,projectId,scene))return null;
            // Once an artwork tap is attempted, the only permissible next
            // action is verifying it in the fullscreen viewer; never retry.
            service.tapCloneChatArtwork(c.window,chosen.bounds.centerX(),chosen.bounds.centerY(),w,h,captured,projectId,scene);
            return chosen;
        }
    }
    private static synchronized boolean delegateAutomaticSave(JarvisAccessibilityService service,String projectId,int scene,WhatsAppCloneChatVision.Candidate candidate){
        return canAct(service,projectId,scene)&&service.startCloneAutomaticSave(projectId,scene,candidate);
    }
    static boolean isSubmittedPrompt(String prompt,CharSequence visible){
        if(visible==null||prompt==null)return false;
        if(prompt.contentEquals(visible))return true;
        String p=prompt.trim().replaceAll("\\s+"," "),v=visible.toString().trim().replaceAll("\\s+"," ");
        if(p.equals(v))return true;
        // An explicitly truncated outgoing bubble, not an approximate match.
        String suffix=v.toLowerCase(Locale.ROOT);
        if(!suffix.endsWith("read more")&&!v.endsWith("और पढ़ें"))return false;
        int n=suffix.endsWith("read more")?"read more".length():"और पढ़ें".length();
        String prefix=v.substring(0,v.length()-n).trim().replaceFirst("(?:\\.\\.\\.|…)$","").trim();
        return prefix.length()>=140&&p.startsWith(prefix);
    }
    static boolean shouldAutoSend(boolean newDraft,boolean badge,boolean exactDraft,boolean knownSend,
                                  boolean quota,boolean alreadyVisible){
        return newDraft&&badge&&exactDraft&&knownSend&&!quota&&!alreadyVisible;
    }
    private static void stop(int scene){latest=report("STOPPED",scene,"Scene changed or assistance cancelled. No more actions.");}
    private static JSONObject report(String status,int scene,String detail){
        JSONObject j=new JSONObject();try{j.put("status",status);j.put("scene",scene);j.put("detail",detail);}catch(Exception ignored){}return j;
    }
    // Inspect only the user-selected active WhatsApp window. Message contents
    // are never logged/stored. Scan the body only after exact Meta AI title.
    private static Chat inspect(JarvisAccessibilityService service,String prompt)throws InterruptedException{
        AccessibilityNodeInfo root=WhatsAppCloneAccessProbe.activeWhatsAppRoot(service);
        if(root==null)return null;
        Chat out=null;
        ArrayDeque<AccessibilityNodeInfo> q=new ArrayDeque<>();
        try{
            Rect r=new Rect();root.getBoundsInScreen(r);
            if(r.isEmpty())return null;
            int top=r.top+(int)(r.height()*.12), bottom=r.top+(int)(r.height()*.60);
            WhatsAppCloneAccessProbe.Header header=WhatsAppCloneAccessProbe.inspectHeader(root,top);
            if(!header.meta)return null;
            out=new Chat(root.getWindowId(),header.badge);
            q.add(AccessibilityNodeInfo.obtain(root));
            int visited=0;
            while(!q.isEmpty()&&visited++<320){
                AccessibilityNodeInfo n=q.removeFirst();
                try{
                    Rect b=new Rect();n.getBoundsInScreen(b);
                    if(n.isVisibleToUser()&&!n.isPassword()&&!b.isEmpty()){
                        if(n.isEditable()&&b.bottom>=bottom&&n.isEnabled()){
                            if(out.composer!=null)out.ambiguous=true;
                            else out.composer=AccessibilityNodeInfo.obtain(n);
                        } else if(!n.isEditable()&&b.top>=top){
                            // Only exact current prompt and explicit quota
                            // markers; no extraction of other message content.
                            CharSequence value=n.getText();
                            if(isSubmittedPrompt(prompt,value)){out.count++;out.promptBottom=Math.max(out.promptBottom,b.bottom);}
                            String cls=n.getClassName()==null?"":n.getClassName().toString();
                            String desc=n.getContentDescription()==null?"":n.getContentDescription().toString().trim().toLowerCase(Locale.ROOT);
                            if((cls.endsWith("ImageView")||desc.equals("image")||desc.equals("photo")||desc.equals("generated image"))
                                &&b.width()>=r.width()*.43)out.images.add(new Rect(b));
                            if(isQuotaNotice(value)||isQuotaNotice(n.getContentDescription()))out.limit=true;
                            if(b.bottom>=bottom&&b.left>=r.left+r.width()*.80&&n.isClickable()&&n.isEnabled()){
                                if(isSendControl(n.getViewIdResourceName(),n.getContentDescription())
                                    ||isExactSendLabel(n.getContentDescription())&&(n.getViewIdResourceName()==null||n.getViewIdResourceName().isEmpty())){
                                    if(out.send!=null)out.ambiguous=true;
                                    else out.send=AccessibilityNodeInfo.obtain(n);
                                }
                                if(isVoiceControl(n.getViewIdResourceName(),n.getContentDescription()))out.mics.add(new Rect(b));
                            }
                        }
                    }
                    for(int i=0;i<n.getChildCount()&&q.size()<320-visited;i++){
                        AccessibilityNodeInfo child=n.getChild(i);if(child!=null)q.addLast(child);
                    }
                }finally{JarvisAccessibilityService.safeRecycle(n);}
            }
            // Not a chat if it does not contain any editable composer. The
            // viewer is handled separately with the existing visual detector.
            if(out.composer==null){out.close();return null;}
            Rect composerBounds=new Rect();out.composer.getBoundsInScreen(composerBounds);
            if(out.send!=null&&!out.safeSend()){JarvisAccessibilityService.safeRecycle(out.send);out.send=null;out.ambiguous=true;}
            if(out.send==null&&!out.ambiguous){
                for(Rect mic:out.mics)if(mic.centerX()>composerBounds.right&&
                    Math.abs(mic.centerY()-composerBounds.centerY())<=Math.max(composerBounds.height(),mic.height()))out.mic=true;
                // Accessibility may expose the visible placeholder as stale
                // or decorated text. For nonempty nodes, verify either exact
                // placeholder + voice control or exact crop OCR + matched mic.
                // A real draft, ambiguous field or Send control is untouched.
                if(!out.empty()){
                    Bitmap screen=service.captureCloneChatScreen(out.window);
                    if(screen!=null){
                        out.screen=screen;
                        out.visualMic=WhatsAppCloneChatVision.emptyMic(screen,composerBounds);
                        out.mic|=out.visualMic;
                        if(!out.empty()&&out.visualMic&&(out.badge||WhatsAppCloneChatVision.badge(screen))){
                            Rect crop=WhatsAppCloneChatVision.emptyMicBounds(screen,composerBounds);
                            CharSequence before=out.composer.getText();
                            if(crop!=null&&before!=null&&WhatsAppCloneHeaderOcr.matchesEmptyComposer(screen,crop)
                                &&sameForeground(service,out.window)&&out.composer.refresh()
                                &&out.composer.getText()!=null&&before.toString().contentEquals(out.composer.getText())){
                                out.visualEmptySnapshot=before.toString();
                            }
                        }
                    }
                }
            }
            Chat found=out;out=null;return found;
        }catch(RuntimeException ignored){return null;}
        finally{
            if(out!=null)out.close();
            while(!q.isEmpty())JarvisAccessibilityService.safeRecycle(q.removeFirst());
            JarvisAccessibilityService.safeRecycle(root);
        }
    }
    static boolean isKnownPlaceholder(CharSequence text){
        if(text==null)return false;
        String t=text.toString().replaceAll("\\p{Cf}","").replaceAll("\\s+"," ").trim().toLowerCase(Locale.ROOT);
        return t.equals("message")||t.equals("type a message")||t.equals("मैसेज")||t.equals("संदेश");
    }
    static boolean emptyComposerText(CharSequence text,boolean showingHint,boolean mic,boolean send){
        return !send&&(text==null||text.length()==0||showingHint||(isKnownPlaceholder(text)&&mic));
    }
    static boolean visualEmptyStillValid(CharSequence current,String snapshot,boolean mic,boolean send){
        return !send&&mic&&current!=null&&snapshot!=null&&snapshot.contentEquals(current);
    }
    static boolean isVoiceControl(String id,CharSequence desc){
        String d=desc==null?"":desc.toString().trim().toLowerCase(Locale.ROOT);
        boolean named=d.equals("voice message")||d.equals("record voice message")||d.equals("voice note")
            ||d.equals("hold to record")||d.equals("microphone")||d.equals("वॉइस मैसेज");
        if(named)return true;
        return "com.whatsapp:id/voice_note_btn".equals(id)||"com.whatsapp:id/voice_note_button".equals(id)
            ||"com.whatsapp:id/voice_message_button".equals(id)||"com.whatsapp:id/mic_button".equals(id);
    }
    static boolean isExactSendLabel(CharSequence desc){
        if(desc==null)return false;
        String d=desc.toString().trim().toLowerCase(Locale.ROOT);
        return d.equals("send")||d.equals("send message")||d.equals("भेजें")||d.equals("मैसेज भेजें");
    }
    static boolean isSendControl(String id,CharSequence desc){
        if(!"com.whatsapp:id/send".equals(id)||desc==null)return false;
        String d=desc.toString().trim().toLowerCase(Locale.ROOT);
        return d.equals("send")||d.equals("send message")||d.equals("भेजें")||d.equals("मैसेज भेजें");
    }
    static boolean isQuotaNotice(CharSequence value){
        if(value==null)return false;
        String s=value.toString().toLowerCase(Locale.ROOT);
        return s.contains("upgrade to create more images")||s.contains("you reached your limit")
            ||s.contains("you've reached your limit")||s.contains("you have reached your limit")
            ||s.contains("image generation limit")||s.contains("media generation limit")
            ||s.contains("media generation की limit")||s.contains("wait until tomorrow")
            ||s.contains("इमेज बनाने की सीमा")||s.contains("लिमिट पूरी हो गई");
    }
    private static final class Chat implements AutoCloseable{
        final int window;final boolean badge;AccessibilityNodeInfo composer,send;
        boolean ambiguous,limit,mic,visualMic;String visualEmptySnapshot;Bitmap screen;int count,promptBottom;final List<Rect> images=new ArrayList<>(),mics=new ArrayList<>();
        Chat(int window,boolean badge){this.window=window;this.badge=badge;}
        boolean empty(){return composer!=null&&!ambiguous&&(emptyComposerText(composer.getText(),
            android.os.Build.VERSION.SDK_INT>=26&&composer.isShowingHintText(),mic,send!=null)
            ||visualEmptyStillValid(composer.getText(),visualEmptySnapshot,visualMic,send!=null));}
        String emptyDiagnostics(){
            CharSequence value=composer==null?null:composer.getText();
            Rect bounds=new Rect();if(composer!=null)composer.getBoundsInScreen(bounds);
            return "Input diagnostics: length="+(value==null?0:value.length())
                +", placeholder="+isKnownPlaceholder(value)+", hint="+(composer!=null&&android.os.Build.VERSION.SDK_INT>=26&&composer.isShowingHintText())
                +", mic="+mic+", visualMic="+visualMic+", screen="+(screen!=null)
                +", cropOCR="+(visualEmptySnapshot!=null)+", send="+(send!=null)+", bounds="+bounds.toShortString()+".";
        }
        boolean safeSend(){
            if(send==null||composer==null||!send.isClickable()||!send.isEnabled())return false;
            Rect s=new Rect(),c=new Rect();send.getBoundsInScreen(s);composer.getBoundsInScreen(c);
            if(s.isEmpty()||c.isEmpty()||s.centerX()<=c.right
                ||Math.abs(s.centerY()-c.centerY())>Math.max(c.height(),s.height()))return false;
            String id=send.getViewIdResourceName();
            return isSendControl(id,send.getContentDescription())
                ||(id==null||id.isEmpty())&&isExactSendLabel(send.getContentDescription());
        }
        Bitmap takeScreen(){Bitmap b=screen;screen=null;return b;}
        int composerTop(){Rect r=new Rect();if(composer!=null)composer.getBoundsInScreen(r);return r.top;}
        boolean exact(String prompt){return composer!=null&&!empty()&&prompt.contentEquals(composer.getText());}
        @Override public void close(){if(screen!=null){screen.recycle();screen=null;}JarvisAccessibilityService.safeRecycle(composer);JarvisAccessibilityService.safeRecycle(send);composer=null;send=null;}
    }
}
