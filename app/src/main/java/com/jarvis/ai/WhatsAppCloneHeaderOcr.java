package com.jarvis.ai;

import android.graphics.Bitmap;
import android.graphics.Rect;
import com.google.android.gms.tasks.Task;
import com.google.android.gms.tasks.Tasks;
import com.google.mlkit.vision.common.InputImage;
import com.google.mlkit.vision.text.Text;
import com.google.mlkit.vision.text.TextRecognition;
import com.google.mlkit.vision.text.TextRecognizer;
import com.google.mlkit.vision.text.latin.TextRecognizerOptions;
import java.util.Locale;
import java.util.concurrent.TimeUnit;

/** Crop-only on-device OCR of the already visually matched fullscreen toolbar.
 * No screenshot or recognized text is saved, logged, or returned. */
final class WhatsAppCloneHeaderOcr {
    private WhatsAppCloneHeaderOcr() {}
    static boolean isExactMetaTitle(String value) {
        if(value==null)return false;
        String v=value.trim().toLowerCase(Locale.ROOT).replaceAll("\\s+"," ");
        return v.equals("meta ai")||v.equals("meta a i")||v.equals("meta ai today")
            ||v.equals("meta ai, today");
    }
    static boolean isOcrTitleWithDate(String value,boolean hasToday){
        if(isExactMetaTitle(value))return true;
        // Latin OCR may confuse uppercase I and lowercase l. Only permit
        // that variant when the separate viewer date line says Today.
        return hasToday&&value!=null&&value.trim().toLowerCase(Locale.ROOT).equals("meta al");
    }
    static boolean matches(Bitmap screen) throws InterruptedException {
        if(screen==null||screen.getWidth()<240)return false;
        int w=screen.getWidth(),h=screen.getHeight();
        // At 360 normalized width, title/date is around x40..160, y35..75.
        // Ignore the artwork, message body, status bar, and right-side action icons.
        int left=Math.round(w*.065f), top=Math.round(w*.075f);
        int right=Math.min(w,Math.round(w*.59f)),bottom=Math.min(h,Math.round(w*.285f));
        if(right<=left||bottom<=top)return false;
        return recognize(screen,new Rect(left,top,right,bottom),false);
    }
    // Only the already matched one-line message entry, never the chat body.
    static boolean matchesEmptyComposer(Bitmap screen,Rect cropBounds)throws InterruptedException{
        if(screen==null||cropBounds==null||cropBounds.isEmpty())return false;
        return recognize(screen,cropBounds,true);
    }
    /**
     * Bounded supplementary OCR for a verified composer crop (supports multiline & scaled rects).
     * Never returns or logs raw prompt text — only privacy-safe metrics and overlap flags.
     */
    static WhatsAppComposerVerifier.OcrSupplement inspectComposerSupplementary(
        Bitmap screen,
        Rect cropBounds,
        String expectedPrompt
    ) throws InterruptedException {
        if (screen == null || cropBounds == null || cropBounds.isEmpty()) {
            return WhatsAppComposerVerifier.OcrSupplement.skipped("NO_BITMAP_OR_BOUNDS");
        }
        int l = Math.max(0, Math.min(screen.getWidth() - 1, cropBounds.left));
        int t = Math.max(0, Math.min(screen.getHeight() - 1, cropBounds.top));
        int r = Math.max(l + 1, Math.min(screen.getWidth(), cropBounds.right));
        int b = Math.max(t + 1, Math.min(screen.getHeight(), cropBounds.bottom));
        if (r - l < 16 || b - t < 12) {
            return WhatsAppComposerVerifier.OcrSupplement.skipped("CROP_TOO_SMALL");
        }
        Bitmap crop = null;
        TextRecognizer recognizer = null;
        Task<Text> task = null;
        try {
            crop = Bitmap.createBitmap(screen, l, t, r - l, b - t);
            recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS);
            task = recognizer.process(InputImage.fromBitmap(crop, 0));
            Text result = Tasks.await(task, 3500L, TimeUnit.MILLISECONDS);
            return WhatsAppComposerVerifier.evaluateOcrSupplement(expectedPrompt, result != null ? result.getText() : "");
        } catch (InterruptedException e) {
            throw e;
        } catch (Exception e) {
            return WhatsAppComposerVerifier.OcrSupplement.skipped("OCR_ERROR_" + e.getClass().getSimpleName());
        } finally {
            final TextRecognizer client = recognizer;
            final Bitmap img = crop;
            if (task != null && !task.isComplete()) {
                task.addOnCompleteListener(Runnable::run, done -> {
                    if (client != null) client.close();
                    if (img != null) img.recycle();
                });
            } else {
                if (client != null) client.close();
                if (img != null) img.recycle();
            }
        }
    }
    // Only a geometrically identified green outgoing bubble in the verified
    // Meta AI chat. Return a boolean exact/unique-prefix match, never OCR text.
    static boolean matchesSubmittedBubble(Bitmap screen,Rect bounds,String expected,
                                           java.util.List<String> scenePrompts)throws InterruptedException{
        Bitmap crop=null;
        TextRecognizer recognizer=null;
        Task<Text> task=null;
        try{
            crop=Bitmap.createBitmap(screen,bounds.left,bounds.top,bounds.width(),bounds.height());
            recognizer=TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS);
            task=recognizer.process(InputImage.fromBitmap(crop,0));
            Text result=Tasks.await(task,3500L,TimeUnit.MILLISECONDS);
            return result!=null&&WhatsAppSubmittedTurn.matchesOcr(expected,result.getText(),scenePrompts);
        }catch(InterruptedException e){throw e;}
        catch(Exception ignored){return false;}
        finally{
            final TextRecognizer client=recognizer;
            final Bitmap img=crop;
            if(task!=null&&!task.isComplete()){
                task.addOnCompleteListener(Runnable::run,done->{if(client!=null)client.close();if(img!=null)img.recycle();});
            }else{if(client!=null)client.close();if(img!=null)img.recycle();}
        }
    }

    /** Image-edit title/subtitle are centered, unlike the normal viewer.
     * Only look at the two fixed toolbar lines. */
    static boolean matchesImageEdit(Bitmap screen)throws InterruptedException{
        if(screen==null||screen.getWidth()<240)return false;
        int w=screen.getWidth();
        Rect area=new Rect(Math.round(w*.36f),Math.round(w*.115f),
            Math.round(w*.66f),Math.min(screen.getHeight(),Math.round(w*.24f)));
        return editorOcr(screen,area,false)!=null;
    }

    /** Only an exact Save/Download menu label is eligible. OCR crop is
     * confined to the top-right popup, above the matched artwork. */
    static Rect findImageEditSave(Bitmap screen,int artworkTop)throws InterruptedException{
        if(screen==null||screen.getWidth()<240)return null;
        int w=screen.getWidth();
        Rect area=new Rect(Math.round(w*.38f),Math.round(w*.08f),w,
            Math.min(artworkTop-5,Math.round(w*.65f)));
        if(area.height()<w*.10)return null;
        return editorOcr(screen,area,true);
    }

    private static Rect editorOcr(Bitmap screen,Rect area,boolean menu)throws InterruptedException{
        Bitmap crop=null;TextRecognizer recognizer=null;Task<Text> task=null;
        try{
            crop=Bitmap.createBitmap(screen,area.left,area.top,area.width(),area.height());
            recognizer=TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS);
            task=recognizer.process(InputImage.fromBitmap(crop,0));
            Text result=Tasks.await(task,3500L,TimeUnit.MILLISECONDS);
            if(result==null)return null;
            boolean title=false,subtitle=false;
            Rect found=null;
            for(Text.TextBlock block:result.getTextBlocks())for(Text.Line line:block.getLines()){
                String value=line.getText().trim();
                if(menu){
                    if(!WhatsAppImageEditVision.saveLabel(value))continue;
                    Rect r=line.getBoundingBox();
                    if(r==null||r.isEmpty())continue;
                    r=new Rect(r);r.offset(area.left,area.top);
                    if(r.width()<screen.getWidth()*.035||r.height()<screen.getWidth()*.012
                        ||r.right>screen.getWidth()||r.bottom>area.bottom)continue;
                    if(found!=null&&!Rect.intersects(found,r))return null;
                    found=r;
                }else{
                    title|=WhatsAppImageEditVision.headerTitle(value);
                    // A Meta Al OCR variant is permitted only together with the
                    // distinct Image edit title and matching artwork geometry.
                    subtitle|=WhatsAppImageEditVision.headerSubtitle(value);
                }
            }
            return menu?found:title&&subtitle?new Rect(area):null;
        }catch(InterruptedException e){throw e;}
        catch(Exception e){return null;}
        finally{
            final TextRecognizer client=recognizer;final Bitmap img=crop;
            if(task!=null&&!task.isComplete()){
                task.addOnCompleteListener(Runnable::run,done->{if(client!=null)client.close();if(img!=null)img.recycle();});
            }else{if(client!=null)client.close();if(img!=null)img.recycle();}
        }
    }
    private static boolean recognize(Bitmap screen,Rect bounds,boolean composer)throws InterruptedException{
        Bitmap crop=null;
        TextRecognizer recognizer=null;
        Task<Text> task=null;
        try{
            crop=Bitmap.createBitmap(screen,bounds.left,bounds.top,bounds.width(),bounds.height());
            recognizer=TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS);
            task=recognizer.process(InputImage.fromBitmap(crop,0));
            Text result=Tasks.await(task,3500L,TimeUnit.MILLISECONDS);
            if(composer)return WhatsAppCloneSceneAssist.isKnownPlaceholder(result.getText());
            boolean today=false;
            for(Text.TextBlock block:result.getTextBlocks())for(Text.Line line:block.getLines())
                if(line.getText().trim().equalsIgnoreCase("today"))today=true;
            for(Text.TextBlock block:result.getTextBlocks())for(Text.Line line:block.getLines())
                if(isOcrTitleWithDate(line.getText(),today))return true;
            return false;
        }catch(InterruptedException e){throw e;}
        catch(Exception ignored){return false;}
        finally{
            final TextRecognizer client=recognizer;
            final Bitmap img=crop;
            if(task!=null&&!task.isComplete()){
                task.addOnCompleteListener(Runnable::run,done->{if(client!=null)client.close();if(img!=null)img.recycle();});
            }else{if(client!=null)client.close();if(img!=null)img.recycle();}
        }
    }
}
