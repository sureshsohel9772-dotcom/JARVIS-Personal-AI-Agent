package com.jarvis.ai;

import android.graphics.*;
import android.text.*;
import androidx.media3.common.VideoFrameProcessingException;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.effect.BitmapOverlay;
import java.io.File;
import java.util.*;

/** Sample 4: fixed canvas, independently traced script-relevant shapes and native key phrases.
 *  Never slices a generated picture into arbitrary columns and never uses generated lettering. */
@UnstableApi
final class Sample4ArtworkOverlay extends BitmapOverlay {
    private static final int W=Sample4PagePlan.WIDTH,H=Sample4PagePlan.HEIGHT;
    private static final int BG=0xfff8faf9,NAVY=0xff123354,CYAN=0xff00a8cd,DOT=0xffe9efef,HIGHLIGHT=0xffdff3fa;
    private final LocalFinalEditPlan plan;
    private final List<Sample4MotionPlan.Page> pages=new ArrayList<>();
    private final Bitmap frame=Bitmap.createBitmap(W,H,Bitmap.Config.ARGB_8888);
    private final Bitmap backdrop=Bitmap.createBitmap(W,H,Bitmap.Config.ARGB_8888);
    private final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG|Paint.FILTER_BITMAP_FLAG);
    private final List<Sample4NativeSketch> sketches=new ArrayList<>();
    private final List<StaticLayout> labels=new ArrayList<>();
    private StaticLayout heading;
    private int loaded=-1;
    Sample4ArtworkOverlay(LocalFinalEditPlan p,List<File> images,List<String> scripts,List<Integer> recovery){
        // Source images and clips remain verified and saved; the final frame is authored natively.
        plan=p;
        for(int i=0;i<scripts.size();i++)pages.add(Sample4MotionPlan.create(p.scenes.get(i),scripts.get(i)));
        Canvas bg=new Canvas(backdrop);bg.drawColor(BG);paint.setColor(DOT);
        for(int y=20;y<H;y+=Sample4PagePlan.DOT_SPACING)
            for(int x=20;x<W;x+=Sample4PagePlan.DOT_SPACING)bg.drawCircle(x,y,1.1f,paint);
    }
    private static int cols(int n){return n<=5?n:Math.min(4,n);}
    private static StaticLayout layout(String s,int width,int desired,int maxHeight){
        TextPaint p=new TextPaint(Paint.ANTI_ALIAS_FLAG);
        p.setTypeface(Typeface.create("sans-serif",Typeface.BOLD));p.setColor(NAVY);
        StaticLayout result=null;
        for(int size=desired;size>=18;size-=2){
            TextPaint tp=new TextPaint(p);tp.setTextSize(size);
            result=StaticLayout.Builder.obtain(s,0,s.length(),tp,Math.max(40,width))
                .setAlignment(Layout.Alignment.ALIGN_CENTER).setIncludePad(true).build();
            if(result.getHeight()<=maxHeight)break;
        }
        return result;
    }
    private void load(int index){
        loaded=index;sketches.clear();labels.clear();
        Sample4MotionPlan.Page page=pages.get(index);
        int n=page.beats.size(),cols=cols(n),rows=(n+cols-1)/cols;
        int width=(W-144)/cols-48;
        heading=page.heading.isEmpty()?null:layout(page.heading,W-240,94,150);
        int rowH=(H-(heading==null?120:285))/rows;
        for(Sample4MotionPlan.Beat b:page.beats){
            sketches.add(b.icon==null?null:Sample4NativeSketch.create(b.icon));
            labels.add(layout(b.label,width,n==1?(b.icon==null?116:84):n<=3?64:n<=5?54:46,Math.max(48,rowH/3)));
        }
    }
    private void drawLabel(Canvas canvas,StaticLayout label,float cx,float top,float alpha,boolean numeric,float cell){
        if(alpha<=0)return;
        float lift=18*(1-alpha);
        int layer=canvas.saveLayerAlpha(cx-label.getWidth()/2f-18,top+lift-12,
            cx+label.getWidth()/2f+18,top+lift+label.getHeight()+35,Math.round(alpha*255));
        canvas.save();canvas.translate(cx-label.getWidth()/2f,top+lift);
        if(numeric){
            paint.setColor(HIGHLIGHT);
            canvas.drawRoundRect(-9,0,label.getWidth()+9,label.getHeight()+9,14,14,paint);
        }
        label.draw(canvas);canvas.restore();
        paint.setColor(CYAN);float line=Math.min(cell*.55f,label.getWidth()*.58f)*alpha;
        float yy=top+lift+label.getHeight()+17;
        canvas.drawRoundRect(cx-line/2,yy,cx+line/2,yy+6,3,3,paint);
        canvas.restoreToCount(layer);
    }
    @Override public Bitmap getBitmap(long timeUs){
        long ms=timeUs/1000L;
        int index=plan.scenes.size()-1;
        for(int i=0;i<plan.scenes.size();i++)if(ms<plan.scenes.get(i).end){index=i;break;}
        if(index!=loaded)load(index);
        Canvas c=new Canvas(frame);
        paint.setAlpha(255);c.drawBitmap(backdrop,0,0,paint);
        LocalFinalEditPlan.Scene scene=plan.scenes.get(index);
        float scroll=Sample4PagePlan.scroll(scene,ms);
        if(scroll>=1f)return frame;
        c.save();c.translate(-W*scroll,0);
        Sample4MotionPlan.Page page=pages.get(index);
        if(heading!=null){
            float a=Sample4PagePlan.ease((ms-page.headingAt)/220f);
            drawLabel(c,heading,W/2f,81,a,false,W);
        }
        int n=page.beats.size(),columns=cols(n),rows=(n+columns-1)/columns;
        float cell=(W-144f)/columns;
        float bodyTop=heading==null?60:275;
        float rowH=(H-bodyTop-85)/rows;
        for(int i=0;i<n;i++){
            Sample4MotionPlan.Beat beat=page.beats.get(i);
            if(ms<beat.start)continue;
            int row=i/columns,col=i%columns,count=Math.min(columns,n-row*columns);
            float cx=W/2f+(col-(count-1)/2f)*cell;
            float y=bodyTop+rowH*row;
            StaticLayout label=labels.get(i);
            Sample4NativeSketch sketch=sketches.get(i);
            float iconSize=Math.min(n==1?465:n<=3?375:310,Math.min(cell*.72f,rowH*.58f));
            float cy=y+rowH*.35f;
            if(sketch!=null){
                float progress=Math.max(0,Math.min(1,(ms-beat.start)/(float)Math.max(1,beat.fillEnd-beat.start)));
                // Subtle per-icon pop only, independent of all other previous icons.
                float scale=.92f+.08f*Sample4PagePlan.ease(progress/.32f);
                float sz=iconSize*scale;
                sketch.draw(c,new RectF(cx-sz/2,cy-sz/2,cx+sz/2,cy+sz/2),progress);
                if(col>0&&sketches.get(i-1)!=null&&rows==1){
                    float a=Sample4PagePlan.ease((ms-beat.start)/180f);
                    float ax=cx-cell/2;
                    paint.setColor(CYAN);paint.setStrokeWidth(5);paint.setAlpha(Math.round(a*255));
                    c.drawLine(ax-24,cy,ax+17,cy,paint);
                    Path arrow=new Path();arrow.moveTo(ax+27,cy);arrow.lineTo(ax+8,cy-11);arrow.lineTo(ax+8,cy+11);arrow.close();
                    c.drawPath(arrow,paint);paint.setAlpha(255);
                }
            }
            long labelFade=Math.max(35,Math.min(180,(Sample4PagePlan.scrollStart(scene)-beat.labelAt)/2));
            float alpha=Sample4PagePlan.ease((ms-beat.labelAt)/(float)labelFade);
            float top=sketch==null?y+(rowH-label.getHeight())/2f:y+rowH*.70f-label.getHeight()/2f;
            drawLabel(c,label,cx,top,alpha,beat.numeric(),cell);
        }
        c.restore();return frame;
    }
    @Override public void release()throws VideoFrameProcessingException{
        try{super.release();}finally{if(!frame.isRecycled())frame.recycle();if(!backdrop.isRecycled())backdrop.recycle();}
    }
}
