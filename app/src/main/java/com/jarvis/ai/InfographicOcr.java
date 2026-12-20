package com.jarvis.ai;

import android.graphics.Bitmap;
import android.graphics.Rect;
import android.util.Log;
import com.google.android.gms.tasks.Task;
import com.google.android.gms.tasks.Tasks;
import com.google.mlkit.vision.common.InputImage;
import com.google.mlkit.vision.text.Text;
import com.google.mlkit.vision.text.TextRecognition;
import com.google.mlkit.vision.text.TextRecognizer;
import com.google.mlkit.vision.text.devanagari.DevanagariTextRecognizerOptions;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

/** Bundled offline Hindi OCR. Only line bounds and temporary strings are used. */
final class InfographicOcr {
    static List<InfographicLayerPlan.Label> read(Bitmap bitmap,int w,int h) throws InterruptedException {
        List<InfographicLayerPlan.Label> labels=new ArrayList<>();
        TextRecognizer recognizer=null;
        Bitmap owned=null;
        try {
            recognizer=TextRecognition.getClient(new DevanagariTextRecognizerOptions.Builder().build());
            float scale=Math.min(1f,2000f/Math.max(bitmap.getWidth(),bitmap.getHeight()));
            int sw=Math.max(1,Math.round(bitmap.getWidth()*scale)),sh=Math.max(1,Math.round(bitmap.getHeight()*scale));
            Bitmap scaled=Bitmap.createScaledBitmap(bitmap,sw,sh,true);
            owned=scaled==bitmap?bitmap.copy(Bitmap.Config.ARGB_8888,false):scaled;
            if(owned==null)return labels;
            final Bitmap input=owned;
            Task<Text> task=recognizer.process(InputImage.fromBitmap(input,0));
            task.addOnCompleteListener(Runnable::run,ignored->input.recycle());
            owned=null; // ML Kit owns the temporary bitmap until completion, even on timeout.
            Text result=Tasks.await(task,12,TimeUnit.SECONDS);
            for(Text.TextBlock block:result.getTextBlocks())for(Text.Line line:block.getLines()){
                Rect r=line.getBoundingBox();if(r==null||line.getText().trim().isEmpty())continue;
                int l=Math.max(0,(int)Math.floor(r.left*w/(double)sw)),t=Math.max(0,(int)Math.floor(r.top*h/(double)sh));
                int right=Math.min(w,(int)Math.ceil(r.right*w/(double)sw)),bottom=Math.min(h,(int)Math.ceil(r.bottom*h/(double)sh));
                if(right>l&&bottom>t)labels.add(new InfographicLayerPlan.Label(new InfographicLayerPlan.Box(l,t,right,bottom),line.getText()));
            }
        } catch(InterruptedException e){throw e;}
        catch(Exception e){Log.w("JarvisInfographic","Offline OCR unavailable; using spatial reveal",e);}
        finally {
            if(owned!=null)owned.recycle();
            if(recognizer!=null)try{recognizer.close();}catch(RuntimeException ignored){}
        }
        return labels;
    }
}
