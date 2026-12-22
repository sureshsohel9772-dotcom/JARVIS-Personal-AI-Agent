package com.jarvis.ai;

import android.graphics.Rect;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.accessibility.AccessibilityNodeInfo;
import java.util.ArrayDeque;
import java.util.Locale;
import org.json.JSONObject;

/**
 * One user-authorized scene in the already user-selected official Meta AI chat.
 * No chat-list traversal, app/profile switching, background sending, or retries.
 * Unverified badge => draft only; the user sends and selects the fresh artwork.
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
        latest=report("WAITING_CHAT",scene,"45 seconds: open only the official Meta AI chat in Clone WhatsApp. No chat is opened by JARVIS.");
        Thread t=new Thread(()->{
            try{execute(service,projectId,scene,prompt);}
            catch(InterruptedException e){Thread.currentThread().interrupt();latest=report("STOPPED",scene,"Stopped. Check the draft or existing sent prompt before continuing.");}
            catch(RuntimeException e){latest=report("ASSIST_FAILED",scene,"Stopped without retry. Check chat/draft, then use manual Save if needed.");}
            finally{running=false;if(finished!=null)finished.run();}
        },"jarvis-clone-scene-assist");
        t.setDaemon(true);t.start();return true;
    }
    private static boolean canAct(JarvisAccessibilityService service,String projectId,int scene){
        return running&&!cancelled&&WhatsAppCloneVisualSaver.isPendingCloneScene(service,projectId,scene);
    }
    private static void execute(JarvisAccessibilityService service,String projectId,int scene,String prompt)throws InterruptedException {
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
                            if(!c.exact(prompt)){latest=report("DRAFT_NOT_EMPTY",scene,"Existing text was not changed. Clear or review it yourself.");return;}
                            // Existing identical draft was not created by this
                            // session; never auto-send it.
                            break;
                        }
                        if(!canAct(service,projectId,scene)){stop(scene);return;}
                        Bundle args=new Bundle();args.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,prompt);
                        if(!sameForeground(service,window)||!c.composer.refresh()||!c.empty()
                            ||!c.composer.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT,args)){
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
            if(shouldAutoSend(filled,c.badge,c.exact(prompt),c.send!=null,c.limit,c.count>0)&&canAct(service,projectId,scene)){
                // Reserve at most one automated send for this scene before
                // clicking, even if the process dies or the UI returns false.
                JarvisAgentRuntime rt=JarvisAgentRuntime.getInstance(service);
                final boolean[] reserved={false};
                boolean saved=rt.getProjectRepository().updateWorkflowArtifacts(projectId,a->{
                    if(a.optInt(ATTEMPT_KEY,0)==scene)return;
                    if(!MetaAiSourcePolicy.isClone(a))return;
                    org.json.JSONArray images=a.optJSONArray("generatedImages");
                    if((images==null?0:images.length())!=scene-1)return;
                    a.put(ATTEMPT_KEY,scene);reserved[0]=true;
                });
                if(saved&&reserved[0]){
                    // Re-resolve the same verified chat after the disk write.
                    try(Chat fresh=inspect(service,prompt)){
                        if(fresh!=null&&fresh.window==window&&fresh.badge&&!fresh.ambiguous&&!fresh.limit
                            &&fresh.count==0&&fresh.exact(prompt)&&fresh.send!=null&&canAct(service,projectId,scene)){
                            autoAttempt=true;
                            boolean tapped=sameForeground(service,window)&&fresh.send.refresh()
                                &&fresh.composer.refresh()&&fresh.exact(prompt)
                                &&isSendControl(fresh.send.getViewIdResourceName(),fresh.send.getContentDescription())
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
                        latest=report("WAITING_NEW_IMAGE_VIEWER",scene,"Exact submitted prompt confirmed. Stay in this chat; open ONLY its new unsaved generated image fullscreen. Auto Save will verify it.");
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
    private static boolean sameForeground(JarvisAccessibilityService service,int window){
        AccessibilityNodeInfo root=WhatsAppCloneAccessProbe.activeWhatsAppRoot(service);
        if(root==null)return false;
        try{return root.getWindowId()==window;}
        finally{JarvisAccessibilityService.safeRecycle(root);}
    }
    private static synchronized boolean delegateSave(JarvisAccessibilityService service,String projectId,int scene){
        return canAct(service,projectId,scene)&&service.startCloneVisualSaveFromAssist(projectId,scene);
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
    private static Chat inspect(JarvisAccessibilityService service,String prompt){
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
                            if(value!=null&&prompt.contentEquals(value))out.count++;
                            if(isQuotaNotice(value)||isQuotaNotice(n.getContentDescription()))out.limit=true;
                            if(b.bottom>=bottom&&n.isClickable()&&n.isEnabled()
                                &&isSendControl(n.getViewIdResourceName(),n.getContentDescription())){
                                if(out.send!=null)out.ambiguous=true;
                                else out.send=AccessibilityNodeInfo.obtain(n);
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
            Chat found=out;out=null;return found;
        }catch(RuntimeException ignored){return null;}
        finally{
            if(out!=null)out.close();
            while(!q.isEmpty())JarvisAccessibilityService.safeRecycle(q.removeFirst());
            JarvisAccessibilityService.safeRecycle(root);
        }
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
        boolean ambiguous,limit;int count;
        Chat(int window,boolean badge){this.window=window;this.badge=badge;}
        boolean empty(){return composer!=null&&(composer.getText()==null||composer.getText().length()==0
            ||(android.os.Build.VERSION.SDK_INT>=26&&composer.isShowingHintText()));}
        boolean exact(String prompt){return composer!=null&&!empty()&&prompt.contentEquals(composer.getText());}
        @Override public void close(){JarvisAccessibilityService.safeRecycle(composer);JarvisAccessibilityService.safeRecycle(send);composer=null;send=null;}
    }
}
