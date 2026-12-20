package com.jarvis.ai;

import android.graphics.*;
import android.text.*;
import androidx.media3.common.VideoFrameProcessingException;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.effect.BitmapOverlay;
import com.google.android.gms.tasks.Tasks;
import com.google.mlkit.vision.common.InputImage;
import com.google.mlkit.vision.text.TextRecognition;
import com.google.mlkit.vision.text.TextRecognizer;
import com.google.mlkit.vision.text.devanagari.DevanagariTextRecognizerOptions;
import com.google.mlkit.vision.text.latin.TextRecognizerOptions;
import java.io.*;
import java.util.*;
import java.util.concurrent.TimeUnit;

/** Full opaque native infographic layer. Flow frames are never used as lettering or art. */
@UnstableApi
final class Sample4ArtworkOverlay extends BitmapOverlay {
    private static final int W=Sample4PagePlan.WIDTH,H=Sample4PagePlan.HEIGHT;
    private static final int BG=0xfff8faf9,NAVY=0xff123354,CYAN=0xff00a8cd,DOT=0xffedf1f1;
    private final LocalFinalEditPlan plan;
    private final List<File> sources;
    private final List<String> scripts;
    private final Set<Integer> fallbackScenes;
    private List<List<Sample4NativeSketch>> nativeIcons;
    private final List<List<String>> groups=new ArrayList<>();
    private final List<List<Long>> revealTimes=new ArrayList<>();
    private final Bitmap frame=Bitmap.createBitmap(W,H,Bitmap.Config.ARGB_8888);
    private Bitmap art;
    private int loaded=-1;
    private final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG|Paint.FILTER_BITMAP_FLAG);
    private List<StaticLayout> labels;
    private List<Rect> crops;
    private List<RectF> destinations;

    Sample4ArtworkOverlay(LocalFinalEditPlan p,List<File> images,List<String> text,List<Integer> recovery) {
        plan=p;sources=images;scripts=text;fallbackScenes=new HashSet<>(recovery);
        for(int i=0;i<text.size();i++){
            List<String> g=Sample4PagePlan.groups(text.get(i));groups.add(g);
            revealTimes.add(Sample4PagePlan.revealTimes(p.scenes.get(i),g));
        }
    }

    /** OCR gates both Hindi and Latin/numeric text in the actual artwork area, never claims OCR is perfect. */
    static List<Integer> validateArtwork(List<File> files,List<String> scripts,LocalFinalVideoService.Cancellation cancel)
        throws Exception {
        List<Integer> rejected=new ArrayList<>();
        TextRecognizer hindi=TextRecognition.getClient(new DevanagariTextRecognizerOptions.Builder().build());
        TextRecognizer latin=TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS);
        try{
            for(int i=0;i<files.size();i++){
                LocalFinalVideoService.check(cancel);
                if(Sample4PagePlan.textOnly(scripts.get(i)))continue;
                Bitmap image=decode(files.get(i));
                try{
                    int count=Sample4PagePlan.groups(scripts.get(i)).size();
                    boolean allGroupsHaveInk=true;
                    for(int j=0;j<count;j++){
                        int pixels=0,ink=0;
                        for(int y=image.getHeight()/10;y<image.getHeight()*.81;y+=6)
                            for(int x=j*image.getWidth()/count;x<(j+1)*image.getWidth()/count;x+=6){
                                int c=image.getPixel(x,y);
                                if(Math.min(Color.red(c),Math.min(Color.green(c),Color.blue(c)))<190)ink++;
                                pixels++;
                            }
                        if(ink<Math.max(2,pixels/500))allGroupsHaveInk=false;
                    }
                    if(!allGroupsHaveInk){rejected.add(i+1);continue;}
                    InputImage input=InputImage.fromBitmap(image,0);
                    String a=Tasks.await(hindi.process(input),15,TimeUnit.SECONDS).getText();
                    String b=Tasks.await(latin.process(input),15,TimeUnit.SECONDS).getText();
                    if(Sample4RecoveryPlan.rejectsArtwork(a,b,true))rejected.add(i+1);
                }finally{image.recycle();}
            }
        }finally{hindi.close();latin.close();}
        return rejected;
    }
    private static Bitmap decode(File file)throws IOException{
        BitmapFactory.Options opt=new BitmapFactory.Options();opt.inJustDecodeBounds=true;
        BitmapFactory.decodeFile(file.getAbsolutePath(),opt);opt.inSampleSize=1;
        while(Math.max(opt.outWidth,opt.outHeight)/opt.inSampleSize>2400)opt.inSampleSize*=2;
        opt.inJustDecodeBounds=false;opt.inPreferredConfig=Bitmap.Config.ARGB_8888;
        Bitmap b=BitmapFactory.decodeFile(file.getAbsolutePath(),opt);
        if(b==null)throw new IOException("Artwork decode failed: "+file.getName());
        if(!Sample4StyleProfile.isAspectRatio16By9(b.getWidth(),b.getHeight())){
            b.recycle();throw new IOException("Artwork must be 16:9: "+file.getName());
        }
        return b;
    }
    private void load(int index)throws IOException{
        if(art!=null){art.recycle();art=null;}loaded=index;
        List<String> g=groups.get(index);int count=g.size();
        nativeIcons=new ArrayList<>();labels=new ArrayList<>();crops=new ArrayList<>();destinations=new ArrayList<>();
        boolean textOnly=Sample4PagePlan.textOnly(scripts.get(index));
        boolean recovered=fallbackScenes.contains(index+1);
        if(!textOnly&&!recovered){
            Bitmap original=decode(sources.get(index));
            // Preserve coloured/dark artwork pixels; blend its near-white background into the fixed canvas.
            art=original.copy(Bitmap.Config.ARGB_8888,true);original.recycle();
            int w=art.getWidth(),h=art.getHeight();int[] row=new int[w];
            for(int y=0;y<h;y++){
                art.getPixels(row,0,w,0,y,w,1);
                for(int x=0;x<w;x++){
                    int c=row[x],r=Color.red(c),gg=Color.green(c),b=Color.blue(c);
                    int min=Math.min(r,Math.min(gg,b)),max=Math.max(r,Math.max(gg,b));
                    if(min>=232&&max-min<=12)row[x]=Color.TRANSPARENT;
                }
                art.setPixels(row,0,w,0,y,w,1);
            }
        }
        float cell=(W-160f)/count;
        for(int i=0;i<count;i++){
            int width=(int)(textOnly?W-240:cell-36);
            TextPaint tp=new TextPaint(Paint.ANTI_ALIAS_FLAG);tp.setTypeface(Typeface.create("sans-serif",Typeface.BOLD));tp.setColor(NAVY);
            StaticLayout label=null;
            for(int size=textOnly?116:count==1?66:52;size>=26;size-=2){
                tp=new TextPaint(tp);tp.setTextSize(size);
                label=StaticLayout.Builder.obtain(g.get(i),0,g.get(i).length(),tp,width)
                    .setAlignment(Layout.Alignment.ALIGN_CENTER).setIncludePad(true).build();
                if(label.getHeight()<= (textOnly?340:290))break;
            }
            if(label==null||label.getHeight()>(textOnly?340:290))throw new IOException("Scene label too long; split the script into shorter scenes");
            labels.add(label);
            List<Sample4NativeSketch> sketches=new ArrayList<>();
            if(recovered)for(Sample4RecoveryPlan.Icon icon:Sample4RecoveryPlan.icons(g.get(i)))sketches.add(Sample4NativeSketch.create(icon));
            nativeIcons.add(sketches);
            if(art!=null){
                int aw=art.getWidth(),ah=art.getHeight();
                Rect crop=new Rect(i*aw/count,(int)(ah*.10f),(i+1)*aw/count,(int)(ah*.81f));
                crops.add(crop);
                float maxW=cell-34,maxH=440f,scale=Math.min(maxW/crop.width(),maxH/crop.height());
                float cx=80+cell*(i+.5f),cy=390;
                destinations.add(new RectF(cx-crop.width()*scale/2,cy-crop.height()*scale/2,
                    cx+crop.width()*scale/2,cy+crop.height()*scale/2));
            }
        }
    }
    @Override public Bitmap getBitmap(long timeUs) {
        long ms=timeUs/1000L;
        int index=plan.scenes.size()-1;
        for(int i=0;i<plan.scenes.size();i++)if(ms<plan.scenes.get(i).end){index=i;break;}
        if(index!=loaded)try{load(index);}catch(IOException e){throw new IllegalStateException(e);}
        Canvas c=new Canvas(frame);c.drawColor(BG);
        paint.setColor(DOT);paint.setAlpha(255);
        for(int y=20;y<H;y+=Sample4PagePlan.DOT_SPACING)
            for(int x=20;x<W;x+=Sample4PagePlan.DOT_SPACING)c.drawCircle(x,y,1.3f,paint);
        LocalFinalEditPlan.Scene scene=plan.scenes.get(index);
        float scroll=Sample4PagePlan.scroll(scene,ms);
        if(scroll>=1f)return frame;
        c.save();c.translate(-W*scroll,0);
        float cell=(W-160f)/labels.size();
        for(int i=0;i<labels.size();i++){
            float alpha=Sample4PagePlan.ease((ms-revealTimes.get(index).get(i))/(float)Sample4PagePlan.FADE_MS);
            if(alpha<=0f)continue;
            int layer=c.saveLayerAlpha(0,0,W,H,Math.round(alpha*255));
            if(art!=null)c.drawBitmap(art,crops.get(i),destinations.get(i),paint);
            StaticLayout label=labels.get(i);
            float cx=80+cell*(i+.5f);
            List<Sample4NativeSketch> sketches=nativeIcons.get(i);
            int n=sketches.size();
            if(n>0){
                float sz=Math.min(310f,(cell-50f)/n-12f);
                long reveal=revealTimes.get(index).get(i);
                long available=Math.max(1,Sample4PagePlan.scrollStart(scene)-reveal-120);
                float per=Math.max(1,Math.min(500f,available/(float)n));
                for(int j=0;j<n;j++){
                    float left=cx-(n*(sz+12)-12)/2f+j*(sz+12);
                    float q=Math.max(0,Math.min(1,(ms-reveal-j*per)/per));
                    sketches.get(j).draw(c,new RectF(left,390-sz/2,left+sz,390+sz/2),q);
                }
            }
            float top=art==null&&n==0?(H-label.getHeight())/2f:665;
            c.save();c.translate(cx-label.getWidth()/2f,top);label.draw(c);c.restore();
            paint.setColor(CYAN);float line=Math.min(cell*.55f,label.getWidth()*.7f);
            float yy=top+label.getHeight()+25;
            c.drawRoundRect(cx-line/2,yy,cx+line/2,yy+6,3,3,paint);
            if(i>0&&art!=null){
                float x=80+cell*i,y=390;
                c.drawLine(x-23,y,x+14,y,paint);
                Path arrow=new Path();arrow.moveTo(x+21,y);arrow.lineTo(x+4,y-10);arrow.lineTo(x+4,y+10);arrow.close();c.drawPath(arrow,paint);
            }
            c.restoreToCount(layer);
        }
        c.restore();return frame;
    }
    @Override public void release()throws VideoFrameProcessingException{
        try{super.release();}finally{if(art!=null){art.recycle();art=null;}if(!frame.isRecycled())frame.recycle();}
    }
}

