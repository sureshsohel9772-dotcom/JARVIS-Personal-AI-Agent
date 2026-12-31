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
    /** OCR only the already identified outgoing-green bubble, never private chats or response text. */
    static boolean matchesOutgoingPrompt(Bitmap screen, Rect bounds, String expectedPrompt,
                                         boolean separateReadMore, java.util.List<String> allPrompts)
        throws InterruptedException {
        if (screen==null||bounds==null||bounds.isEmpty()||bounds.left<0||bounds.top<0
            ||bounds.right>screen.getWidth()||bounds.bottom>screen.getHeight()) return false;
        Bitmap crop=null;
        TextRecognizer recognizer=null;
        Task<Text> task=null;
        try {
            crop=Bitmap.createBitmap(screen,bounds.left,bounds.top,bounds.width(),bounds.height());
            recognizer=TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS);
            task=recognizer.process(InputImage.fromBitmap(crop,0));
            Text result=Tasks.await(task,3500L,TimeUnit.MILLISECONDS);
            return result!=null && WhatsAppCloneTurnEvidence.matches(expectedPrompt,result.getText(),
                separateReadMore,allPrompts);
        } catch(InterruptedException e){throw e;}
        catch(Exception ignored){return false;}
        finally{
            final TextRecognizer client=recognizer;
            final Bitmap img=crop;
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
