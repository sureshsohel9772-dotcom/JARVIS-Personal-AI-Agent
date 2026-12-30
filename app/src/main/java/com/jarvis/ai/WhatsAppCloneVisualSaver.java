package com.jarvis.ai;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Rect;
import android.os.SystemClock;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** Single user-confirmed image only, no sending or chat navigation. */
final class WhatsAppCloneVisualSaver {
    private static volatile boolean running, cancelled;
    private static volatile JSONObject latest = report("NOT_RUN",0,"No visual save started.");
    private WhatsAppCloneVisualSaver() {}
    static boolean isRunning(){return running;}
    static void cancel(){cancelled=true;}
    static JSONObject result(){return latest;}

    static synchronized boolean start(JarvisAccessibilityService service,String projectId,int scene,Runnable finished){
        return start(service,projectId,scene,null,false,finished);
    }
    static synchronized boolean start(JarvisAccessibilityService service,String projectId,int scene,
            WhatsAppCloneChatVision.Candidate expected,boolean deferRecheck,Runnable finished){
        if(running || service==null || scene<=0)return false;
        cancelled=false;running=true;
        latest=report("WAITING_VIEWER",scene,"Open only the current scene's Meta AI image in Clone WhatsApp, fullscreen. No other image will be selected by JARVIS.");
        Thread thread=new Thread(()->{
            try { execute(service,projectId,scene,expected,deferRecheck); }
            catch(InterruptedException e){Thread.currentThread().interrupt();latest=report("STOPPED",scene,"Visual save stopped. Check Gallery before retrying.");}
            catch(RuntimeException ex){latest=report("VISUAL_SAVE_FAILED",scene,"Unable to verify the save. Check Gallery and import the correct image manually.");}
            finally{running=false;if(finished!=null)finished.run();}
        },"jarvis-clone-visual-save");thread.setDaemon(true);thread.start();return true;
    }

    static boolean canAct(Context context,String projectId,int scene){
        return running && !cancelled && isPendingCloneScene(context,projectId,scene);
    }

    static boolean isPendingCloneScene(Context context,String projectId,int scene){
        if (!JarvisAccessibilityService.isServiceRunning()) return false;
        JarvisAgentRuntime runtime=JarvisAgentRuntime.getInstance(context);
        TaskModels.TaskSnapshot snapshot=runtime.getTaskEngine().getSnapshot();
        TaskModels.TaskRecord task=snapshot.currentTask;
        TaskModels.TaskStepRecord step=task==null?null:task.getCurrentStep();
        if(task==null||!projectId.equals(task.projectId)
            ||(task.state!=TaskModels.TaskState.WAITING_USER&&task.state!=TaskModels.TaskState.RUNNING)
            ||step==null||!TaskModels.ProductionStepType.META_AI_IMAGE_GENERATION.name().equals(step.stepKey))return false;
        JSONObject a=runtime.getProjectRepository().loadWorkflowArtifacts(projectId);
        JSONArray images=a==null?null:a.optJSONArray("generatedImages");
        return MetaAiSourcePolicy.isClone(a) && (images==null?0:images.length())==scene-1;
    }

    private static void execute(JarvisAccessibilityService service,String projectId,int scene,WhatsAppCloneChatVision.Candidate expected,boolean deferRecheck) throws InterruptedException {
        long deadline=SystemClock.elapsedRealtime()+45000;
        boolean sawWhatsApp=false,sawCandidate=false,sawScreen=false,sawGlyph=false,
            sawHeader=false,sawArtwork=false,sawRepeat=false,sawEditor=false;
        while(canAct(service,projectId,scene)&&SystemClock.elapsedRealtime()<deadline){
            int window=WhatsAppCloneAccessProbe.visibleWhatsAppViewerCandidateWindow(service);
            if(window<0){
                sawWhatsApp |= WhatsAppCloneAccessProbe.activeWhatsAppVisible(service);
                Thread.sleep(600);continue;
            }
            sawWhatsApp=true;sawCandidate=true;
            Bitmap first=service.captureCloneViewerScreen(window);
            WhatsAppViewerDownloadDetector.Hit hit=null;
            WhatsAppImageEditVision.Hit editor=null;
            Fingerprint preview=null;
            int width=0,height=0;
            boolean firstHeader=false;
            if(first!=null)try{
                sawScreen=true;width=first.getWidth();height=first.getHeight();
                hit=WhatsAppViewerDownloadDetector.find(first::getPixel,width,height);
                if(hit!=null){
                    sawGlyph=true;
                    firstHeader=WhatsAppCloneAccessProbe.hasMetaViewerHeader(service,window)
                        ||WhatsAppCloneHeaderOcr.matches(first);
                    if(firstHeader){sawHeader=true;preview=Fingerprint.fromViewer(first);}
                } else {
                    editor=WhatsAppImageEditVision.find(first::getPixel,width,height);
                    if(editor!=null){
                        sawEditor=true;
                        firstHeader=WhatsAppCloneAccessProbe.hasImageEditHeader(service,window)
                            ||WhatsAppCloneHeaderOcr.matchesImageEdit(first);
                        if(firstHeader){sawHeader=true;preview=Fingerprint.fromEditor(first);}
                    }
                }
                if(preview!=null)sawArtwork=true;
            }finally{first.recycle();}
            if((hit==null&&editor==null)||!firstHeader||preview==null||(expected!=null&&!expected.matches(preview,12.0))){Thread.sleep(600);continue;}
            latest=report("VIEWER_MATCH_FOUND",scene,editor!=null?
                "Meta AI Image edit and matched artwork found. Checking the same editor before opening its menu.":
                "Meta AI toolbar and visual Download arrow found. Verifying the same viewer.");
            // Baseline is captured before the second, freshest visual match.
            boolean full=MediaPermissionHelper.checkMediaPermission(service)==MediaPermissionHelper.PermissionStatus.FULL_GRANTED;
            MediaStoreImageScanner.MediaScanner scanner=full?MediaStoreImageScanner.createAndroidScanner(service,500):null;
            MediaStoreImageScanner.MediaBaseline baseline=scanner==null?null:scanner.captureBaseline();
            Thread.sleep(450);
            if(!canAct(service,projectId,scene)){latest=report("STOPPED",scene,"No click performed.");return;}
            Bitmap second=service.captureCloneViewerScreen(window);
            long secondCaptured=SystemClock.elapsedRealtime();
            WhatsAppViewerDownloadDetector.Hit confirmed=null;
            WhatsAppImageEditVision.Hit confirmedEditor=null;
            Fingerprint secondPreview=null;
            boolean secondHeader=false;
            if(second!=null)try{
                if(second.getWidth()==width&&second.getHeight()==height) {
                    if(editor!=null){
                        confirmedEditor=WhatsAppImageEditVision.find(second::getPixel,width,height);
                        if(confirmedEditor!=null){
                            secondHeader=WhatsAppCloneAccessProbe.hasImageEditHeader(service,window)
                                ||WhatsAppCloneHeaderOcr.matchesImageEdit(second);
                            if(secondHeader)secondPreview=Fingerprint.fromEditor(second);
                        }
                    }else{
                        confirmed=WhatsAppViewerDownloadDetector.find(second::getPixel,width,height);
                        if(confirmed!=null){
                            secondHeader=WhatsAppCloneAccessProbe.hasMetaViewerHeader(service,window)
                                ||WhatsAppCloneHeaderOcr.matches(second);
                            if(secondHeader)secondPreview=Fingerprint.fromViewer(second);
                        }
                    }
                }
            }finally{second.recycle();}
            // Two independent toolbar-identity checks, same visible landscape
            // and icon location; no blind coordinate or retry click.
            if(!secondHeader||!(editor!=null?WhatsAppImageEditVision.same(editor,confirmedEditor,width):
                    WhatsAppViewerDownloadDetector.same(hit,confirmed,width))
                ||secondPreview==null||!preview.matches(secondPreview,5.0)||(expected!=null&&!expected.matches(secondPreview,12.0))){Thread.sleep(550);continue;}
            sawRepeat=true;
            if(!canAct(service,projectId,scene)){latest=report("STOPPED",scene,"No click performed.");return;}
            if(confirmedEditor!=null){
                // A separate menu-opening gesture is not a download and cannot
                // select the nearby Forward button. Still require two exact
                // Save-label and artwork checks after opening it.
                String outcome=saveFromImageEditMenu(service,projectId,scene,window,width,height,
                    secondCaptured,confirmedEditor,secondPreview,expected);
                if(!"DOWNLOAD_TAPPED".equals(outcome)){
                    latest=report(outcome,scene,"Image edit matched; "+outcome+
                        ". No repeat Send or blind Save click. Check the editor menu/Gallery.");return;
                }
            }else{
                latest=report("DOWNLOAD_MATCHED",scene,"Two matching viewer checks; tapping only the Download arrow once.");
                boolean clicked=service.tapCloneViewerDownload(window,confirmed.x,confirmed.y,width,height,secondCaptured,projectId,scene);
                if(!clicked){latest=report("CLICK_NOT_CONFIRMED",scene,"No repeated click. Check whether image was saved; import manually if available.");return;}
            }
            latest=report("DOWNLOAD_TAPPED",scene,"Download tapped once. Verifying fresh Gallery file.");
            if(scanner==null || baseline==null || !baseline.snapshotComplete){
                latest=report("IMPORT_REQUIRED",scene,"Download tapped. Full MediaStore access/baseline unavailable; check Gallery and import only this image.");return;
            }
            if(!canAct(service,projectId,scene)){latest=report("IMPORT_REQUIRED",scene,"Download tapped; project changed. Check Gallery; import manually.");return;}
            List<MediaStoreImageScanner.DiscoveredImage> rows=scanner.findNewImagesSince(baseline,18000);
            if(!canAct(service,projectId,scene)){latest=report("IMPORT_REQUIRED",scene,"Download tapped; project changed. Import manually.");return;}
            List<MediaStoreImageScanner.DiscoveredImage> candidates=new ArrayList<>();
            for(MediaStoreImageScanner.DiscoveredImage row:rows)if(isWhatsAppOrigin(row))candidates.add(row);
            if(candidates.size()!=1){latest=report("IMPORT_REQUIRED",scene,
                "Download tapped; no uniquely attributable fresh WhatsApp file ("+candidates.size()+"). Select the correct image using Import Images.");return;}
            MediaStoreImageScanner.DiscoveredImage row=candidates.get(0);
            JarvisAgentRuntime runtime=JarvisAgentRuntime.getInstance(service);
            ImageArtifactImporter importer=new ImageArtifactImporter(service,runtime.getProjectRepository(),new ArtifactVerifier());
            ImageArtifactImporter.ImageImportCandidate candidate=new ImageArtifactImporter.ImageImportCandidate(
                row.uri,row.displayName,"whatsapp_clone_visual_save",row.mediaStoreId,row.dateAddedSec,
                row.streamSupplier,row.updatedExistingRow,row.volumeName);
            ImageArtifactImporter.CandidateProbe probe=importer.probeCandidate(projectId,candidate,0);
            try {
                if(!probe.verified || probe.cachedTempFile==null || probe.width<1 || probe.height<1
                    || Math.abs(probe.width/(double)probe.height-16.0/9.0)>.18){
                    latest=report("IMPORT_REQUIRED",scene,"Fresh file failed landscape/image verification; import manually.");return;
                }
                BitmapFactory.Options options=new BitmapFactory.Options();
                options.inSampleSize=Math.max(1,Integer.highestOneBit(Math.min(probe.width,probe.height)/144));
                Bitmap decoded=BitmapFactory.decodeFile(probe.cachedTempFile.getAbsolutePath(),options);
                Fingerprint actual=null;
                if(decoded!=null)try{actual=Fingerprint.fromImage(decoded,0,0,decoded.getWidth(),decoded.getHeight());}finally{decoded.recycle();}
                if(actual==null||!secondPreview.matches(actual,12.0)||!canAct(service,projectId,scene)){
                    latest=report("IMPORT_REQUIRED",scene,"Saved image could not be matched confidently to the open artwork; import manually.");return;
                }
                // Copy the EXACT preverified file, not a second mutable MediaStore read.
                ImageArtifactImporter.ImageImportCandidate checked=new ImageArtifactImporter.ImageImportCandidate(
                    null,row.displayName,"whatsapp_clone_visual_save",row.mediaStoreId,row.dateAddedSec,
                    probe.openCachedStreamSupplier(),row.updatedExistingRow,row.volumeName);
                ImageArtifactImporter.ImportBatchResult result=importer.importAndVerifyImages(projectId,Collections.singletonList(checked));
                if(result.updated && result.importedCount==1 && result.totalVerifiedCount==scene){
                    latest=report("VERIFIED",scene,"Scene "+scene+" saved and SHA-256 verified. Next scene ready.");
                    if(!deferRecheck)runtime.getTaskEngine().recheckWaitingStep("WhatsApp Clone scene "+scene+" verified.");
                }else latest=report("IMPORT_REQUIRED",scene,"No new scene committed. Check Gallery/import manually.");
                return;
            }finally{probe.cleanup();}
        }
        boolean stopped=cancelled||!canAct(service,projectId,scene);
        latest=report(stopped?"STOPPED":"VIEWER_OR_ICON_NOT_VERIFIED",scene,
            "No click performed. WhatsApp active="+sawWhatsApp
                +"; no-composer viewer candidate="+sawCandidate
                +"; screenshot="+sawScreen+"; Download glyph="+sawGlyph
                +"; Meta AI toolbar (node/OCR)="+sawHeader+"; artwork="+sawArtwork
                +"; repeated match="+sawRepeat+"; Image edit layout="+sawEditor+".");
    }

    private static String saveFromImageEditMenu(JarvisAccessibilityService service,String projectId,int scene,
            int window,int width,int height,long captured,WhatsAppImageEditVision.Hit editor,
            Fingerprint preview,WhatsAppCloneChatVision.Candidate expected)throws InterruptedException{
        latest=report("IMAGE_EDIT_MENU_MATCHED",scene,"Opening only the verified Image edit overflow menu.");
        if(!service.tapCloneViewerDownload(window,editor.x,editor.y,width,height,captured,projectId,scene))
            return "IMAGE_EDIT_MENU_NOT_OPENED";
        long until=SystemClock.elapsedRealtime()+8500L;
        Rect previous=null;
        int previousWindow=-1;
        while(canAct(service,projectId,scene)&&SystemClock.elapsedRealtime()<until){
            Thread.sleep(450);
            int active=WhatsAppCloneAccessProbe.visibleWhatsAppViewerCandidateWindow(service);
            if(active<0){previous=null;continue;}
            Bitmap menu=service.captureCloneViewerScreen(active);
            long time=SystemClock.elapsedRealtime();
            Rect save=null;
            if(menu!=null)try{
                if(menu.getWidth()==width&&menu.getHeight()==height){
                    Fingerprint current=Fingerprint.fromEditor(menu);
                    if(current!=null&&preview.matches(current,5.0)&&(expected==null||expected.matches(current,12.0))){
                        save=WhatsAppCloneAccessProbe.findImageEditSaveNode(service,active,width,editor.top);
                        if(save==null)save=WhatsAppCloneHeaderOcr.findImageEditSave(menu,editor.top);
                    }
                }
            }finally{menu.recycle();}
            if(save==null){previous=null;continue;}
            if(previous!=null&&active==previousWindow&&
                Math.abs(previous.centerX()-save.centerX())<=width/100
                &&Math.abs(previous.centerY()-save.centerY())<=width/100
                &&Rect.intersects(previous,save)){
                if(!canAct(service,projectId,scene))return "STOPPED";
                latest=report("IMAGE_EDIT_SAVE_VERIFIED",scene,"Two matching exact Save/Download labels; saving only the current artwork.");
                return service.tapCloneViewerDownload(active,save.centerX(),save.centerY(),width,height,time,projectId,scene)
                    ?"DOWNLOAD_TAPPED":"CLICK_NOT_CONFIRMED";
            }
            previous=save;previousWindow=active;
        }
        return canAct(service,projectId,scene)?"IMAGE_EDIT_SAVE_OPTION_NOT_VERIFIED":"STOPPED";
    }

    static boolean isWhatsAppOrigin(MediaStoreImageScanner.DiscoveredImage row){
        if(row==null||row.isPending||row.sizeBytes<=0)return false;
        String path=row.relativePath.toLowerCase(Locale.ROOT);
        String bucket=row.bucketDisplayName.toLowerCase(Locale.ROOT);
        return UiCheckHelper.isWhatsAppPackage(row.ownerPackage)||path.contains("/whatsapp/")||path.startsWith("whatsapp/")
            ||bucket.equals("whatsapp images");
    }

    private static JSONObject report(String status,int scene,String detail){
        JSONObject j=new JSONObject();
        try{j.put("status",status);j.put("scene",scene);j.put("detail",detail);}catch(JSONException ignored){}
        return j;
    }

    /** Small in-memory average RGB grid: never persist screenshot or fingerprint. */
    static final class Fingerprint{
        final int[] rgb;
        Fingerprint(int[] rgb){this.rgb=rgb;}
        static Fingerprint fromViewer(Bitmap b){
            int w=b.getWidth(),h=b.getHeight();
            // Find the bounded white landscape art band, not toolbar or toast.
            int mid=h/2, first=-1,last=-1,step=Math.max(1,w/360);
            for(int y=Math.max(h/5,mid-w/2);y<Math.min(h*4/5,mid+w/2);y+=step){
                int bright=0;
                for(int x:new int[]{w/50,w/20,w*19/20,w*49/50}){
                    int c=b.getPixel(x,y);
                    if(((c>>16)&255)+((c>>8)&255)+(c&255)>390)bright++;
                }
                if(bright>=3){if(first<0)first=y; last=y;}
            }
            if(first<0||last<=first||Math.abs(w/(double)(last-first+step)-16.0/9.0)>.23)return null;
            return fromImage(b,0,first,w,Math.min(h,last+step));
        }
        static Fingerprint fromEditor(Bitmap b){
            WhatsAppImageCardBounds.Bounds card=WhatsAppImageEditVision.artwork(b::getPixel,b.getWidth(),b.getHeight());
            if(card==null)return null;
            // Restore the 16:9 bounds around the measured center; rounded
            // corners clip edge probes but not the actual landscape pixels.
            int center=(card.top+card.bottom)/2,half=(int)Math.round((card.right-card.left)*9.0/32);
            return fromImage(b,card.left,Math.max(0,center-half),card.right,Math.min(b.getHeight(),center+half));
        }
        static Fingerprint fromImage(Bitmap b,int l,int t,int r,int bot){
            if(r<=l||bot<=t)return null;
            int[] rgb=new int[16*9*3];int i=0;
            for(int y=0;y<9;y++)for(int x=0;x<16;x++){
                int rr=0,gg=0,bb=0,n=0;
                for(int sy=0;sy<5;sy++)for(int sx=0;sx<5;sx++){
                    int px=l+(int)((x+(sx+.5)/5.0)*(r-l)/16.0);
                    int py=t+(int)((y+(sy+.5)/5.0)*(bot-t)/9.0);
                    int c=b.getPixel(Math.min(r-1,px),Math.min(bot-1,py));
                    rr+=(c>>16)&255;gg+=(c>>8)&255;bb+=c&255;n++;
                }
                rgb[i++]=rr/n;rgb[i++]=gg/n;rgb[i++]=bb/n;
            }
            return new Fingerprint(rgb);
        }
        boolean matches(Fingerprint other,double threshold){
            if(other==null||rgb.length!=other.rgb.length)return false;
            long diff=0,contrast=0;
            for(int i=0;i<rgb.length;i++){diff+=Math.abs(rgb[i]-other.rgb[i]);contrast+=255-rgb[i];}
            return contrast/(double)rgb.length>5 && diff/(double)rgb.length<=threshold;
        }
    }
}
