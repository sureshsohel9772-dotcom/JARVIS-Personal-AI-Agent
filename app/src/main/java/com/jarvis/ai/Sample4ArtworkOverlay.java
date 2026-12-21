package com.jarvis.ai;

import android.graphics.*;
import android.text.*;
import androidx.media3.common.VideoFrameProcessingException;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.effect.BitmapOverlay;
import java.io.File;
import java.util.*;

/** Native Sample 4 layout: sparse canvas, multi-part sketches, contextual labels, cohesive page scroll. */
@UnstableApi
final class Sample4ArtworkOverlay extends BitmapOverlay {
    private static final int W=Sample4PagePlan.WIDTH,H=Sample4PagePlan.HEIGHT;
    private static final int BG=0xfff9fbfb,NAVY=0xff143253,CYAN=0xff00a8cd,DOT=0xffeaf0f0,
        HIGHLIGHT=0xffdceff5,MUTED=0xff365c73;
    private final LocalFinalEditPlan plan;
    private final long timeOffsetUs;
    private final List<File> sources;
    private final Set<Integer> adaptiveScenes;
    private final Map<Integer,Sample4SourceTimeline> timelines;
    private Sample4SourceTimeline sourceTimeline;
    private float artLeft,artTop,artScale;
    private float[] sourceLabelCenters,sourceLabelWidths,sourceLabelTops,sourceLabelScales;
    private Sample4AdaptiveArtwork.PageArtwork sourcePage;
    private final List<Sample4NativeSketch> supplements=new ArrayList<>();
    private final List<Sample4MotionPlan.Page> pages=new ArrayList<>();
    private final Bitmap frame=Bitmap.createBitmap(W,H,Bitmap.Config.ARGB_8888);
    private final Bitmap backdrop=Bitmap.createBitmap(W,H,Bitmap.Config.ARGB_8888);
    private final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG|Paint.FILTER_BITMAP_FLAG);
    private final List<Sample4NativeSketch> sketches=new ArrayList<>();
    private final List<StaticLayout> labels=new ArrayList<>(),prefixes=new ArrayList<>();
    private StaticLayout heading;
    private int loaded=-1;
    Sample4ArtworkOverlay(LocalFinalEditPlan p,List<File> images,List<String> scripts,Set<Integer> approved){
        this(p,images,scripts,approved,Collections.emptyMap());
    }
    Sample4ArtworkOverlay(LocalFinalEditPlan p,List<File> images,List<String> scripts,Set<Integer> approved,Map<Integer,Sample4SourceTimeline> clocks){
        this(p,images,scripts,approved,clocks,0L);
    }
    /** Chunk-local encoder timestamps are translated to the unchanged global clock. */
    Sample4ArtworkOverlay(LocalFinalEditPlan p,List<File> images,List<String> scripts,Set<Integer> approved,Map<Integer,Sample4SourceTimeline> clocks,long offsetMs){
        plan=p;sources=images;adaptiveScenes=approved;timelines=clocks;timeOffsetUs=offsetMs*1000L;
        for(int i=0;i<scripts.size();i++)pages.add(Sample4MotionPlan.create(p.scenes.get(i),scripts.get(i)));
        Canvas bg=new Canvas(backdrop);bg.drawColor(BG);paint.setColor(DOT);
        // Fixed coordinates and very faint dots. No AI artwork or background regeneration.
        for(int y=20;y<H;y+=Sample4PagePlan.DOT_SPACING)
            for(int x=20;x<W;x+=Sample4PagePlan.DOT_SPACING)bg.drawCircle(x,y,1.25f,paint);
    }
    private float bodyTop(){return heading==null?58:Math.max(190,67+heading.getHeight()+65);}
    private void clearSourceArt(){
        if(sourcePage!=null)sourcePage.recycle();
        sourcePage=null;sourceTimeline=null;supplements.clear();
    }
    private float aspect(int i){
        Sample4NativeSketch sketch=sketches.get(i);
        return sketch!=null?sketch.aspect():0;
    }
    private static StaticLayout layout(String s,int width,int desired,int maxHeight,boolean bold,boolean oneLine){
        TextPaint p=new TextPaint(Paint.ANTI_ALIAS_FLAG);
        p.setTypeface(Typeface.create("sans-serif",bold?Typeface.BOLD:Typeface.NORMAL));p.setColor(bold?NAVY:MUTED);
        StaticLayout result=null;
        for(int size=desired;size>=18;size-=2){
            TextPaint tp=new TextPaint(p);tp.setTextSize(size);
            result=StaticLayout.Builder.obtain(s,0,s.length(),tp,Math.max(40,width))
                .setAlignment(Layout.Alignment.ALIGN_CENTER).setIncludePad(true).build();
            if(result.getHeight()<=maxHeight&&(!oneLine||result.getLineCount()==1||size<=44))break;
        }
        return result;
    }
    private void load(int index){
        loaded=index;sketches.clear();labels.clear();prefixes.clear();clearSourceArt();
        Sample4MotionPlan.Page page=pages.get(index);
        if(adaptiveScenes.contains(index+1)){
            try{sourceTimeline=timelines.get(index+1);
                sourcePage=Sample4AdaptiveArtwork.load(sources.get(index),page,sourceTimeline);
                if(sourceTimeline==null)sourceTimeline=Sample4SourceTimeline.create(plan.scenes.get(index),page,sourcePage.layout);
                for(Sample4ArtworkSlots.Part p:sourcePage.layout.parts){
                    Sample4MotionPlan.Beat b=page.beats.get(p.beat);
                    supplements.add(p.supplement&&b.icon!=null?Sample4NativeSketch.create(b):null);
                }
            }
            catch(java.io.IOException e){throw new IllegalStateException("Verified adaptive illustration changed",e);}
        }
        int n=page.beats.size(),columns=Sample4PagePlan.layoutColumns(page.beats),rows=(n+columns-1)/columns;
        int width=(W-88)/columns-24;
        heading=page.heading.isEmpty()?null:layout(page.heading,W-240,98,150,true,true);
        int rowH=(int)((H-bodyTop()-56)/rows);
        for(Sample4MotionPlan.Beat b:page.beats){
            // An approved source cell wins even when the keyword also has a native icon.
            sketches.add(b.icon==null||sourcePage!=null?null:Sample4NativeSketch.create(b));
            boolean illustrated=b.icon!=null||sourcePage!=null;
            int font=n==1?(illustrated?82:114):n<=3?68:n<=5?60:48;
            labels.add(layout(b.mainLabel(),width,font,Math.max(48,rowH/3),true,n<=3&&b.highlighted()));
            prefixes.add(b.prefix().isEmpty()?null:layout(b.prefix(),width,n<=3?47:37,Math.max(32,rowH/7),false,true));
        }
        if(sourcePage!=null)layoutSourceLabels(page);
    }
    private void layoutSourceLabels(Sample4MotionPlan.Page page){
        int n=page.beats.size();
        float top=bodyTop();
        List<Sample4SourceTimeline.LabelGroup> groups=sourceTimeline.labelGroups(page);
        int maxStack=1;
        for(Sample4SourceTimeline.LabelGroup group:groups)maxStack=Math.max(maxStack,group.beats.size());
        // Reserve real space for all labels, then center the uncut art above them.
        // When one illustration explains multiple spoken phrases, stack those
        // complete phrases immediately beneath the same illustration.
        float band=Math.min((H-top)*.60f,Math.max(205,75+135*maxStack));
        float bottom=H-45-band,available=Math.max(80,bottom-top);
        Sample4ArtworkSlots.Bounds root=sourcePage.layout.canvas;
        artScale=Math.min((W-128f)/root.width(),available/root.height());
        artLeft=(W-root.width()*artScale)/2f;
        artTop=top+(available-root.height()*artScale)/2f;
        sourceLabelCenters=new float[n];sourceLabelWidths=new float[n];
        sourceLabelTops=new float[n];sourceLabelScales=new float[n];
        float[] centers=new float[groups.size()];
        for(int i=0;i<groups.size();i++)centers[i]=artLeft+(groups.get(i).center()-root.l)*artScale;
        for(int g=0;g<groups.size();g++){
            Sample4SourceTimeline.LabelGroup group=groups.get(g);
            float cx=centers[g],left=g==0?40:(centers[g-1]+cx)/2f;
            float right=g==groups.size()-1?W-40:(cx+centers[g+1])/2f;
            // Use the entire non-overlapping label column rather than the symmetric
            // width around an off-centre icon. The column centre stays near the artwork
            // and avoids tiny labels on illustrations near the edge.
            float cell=Math.max(40,right-left-24);
            float labelCx=(left+right)/2f;
            float labelTop=artTop+(group.bottom-root.t)*artScale+30;
            float room=Math.max(40,H-45-labelTop);
            int budget=Math.max(26,(int)(room/group.beats.size()-18));
            float total=0;
            for(int i:group.beats){
                Sample4MotionPlan.Beat b=page.beats.get(i);
                int font=n==1?82:groups.size()<=3?68:groups.size()<=5?60:48;
                StaticLayout prefix=b.prefix().isEmpty()?null:layout(b.prefix(),(int)cell,43,Math.max(24,budget/3),false,true);
                prefixes.set(i,prefix);
                labels.set(i,layout(b.mainLabel(),(int)cell,font,Math.max(24,budget-(prefix==null?0:prefix.getHeight()+9)),true,false));
                total+=labelHeight(i)+18;
            }
            // Rare dense or unusually long clauses remain fully visible; scale
            // the whole text group only if even the smallest measured layouts
            // exceed available space. Never truncate a native Hindi glyph.
            float fitted=Math.min(1f,room/Math.max(1,total+22));
            float y=labelTop;
            for(int i:group.beats){
                sourceLabelCenters[i]=labelCx;sourceLabelWidths[i]=cell;
                sourceLabelTops[i]=y;sourceLabelScales[i]=fitted;
                y+=(labelHeight(i)+18)*fitted;
            }
        }
    }
    private float labelHeight(int i){
        return labels.get(i).getHeight()+(prefixes.get(i)==null?0:prefixes.get(i).getHeight()+9);
    }
    private static float textWidth(StaticLayout label){
        float w=0;for(int i=0;i<label.getLineCount();i++)w=Math.max(w,label.getLineWidth(i));return w;
    }
    private void drawText(Canvas c,StaticLayout label,float cx,float top){
        c.save();c.translate(cx-label.getWidth()/2f,top);label.draw(c);c.restore();
    }
    private void drawHeading(Canvas c,StaticLayout label,float cx,float top,float alpha){
        if(alpha<=0)return;
        int layer=c.saveLayerAlpha(0,top-10,W,top+label.getHeight()+45,Math.round(alpha*255));
        drawText(c,label,cx,top);
        float w=Math.min(W*.52f,textWidth(label)*.76f)*alpha;
        float y=top+label.getHeight()+19;
        paint.setColor(CYAN);paint.setAlpha(255);c.drawRoundRect(cx-w/2,y,cx+w/2,y+6,3,3,paint);
        c.restoreToCount(layer);
    }
    private void drawLabel(Canvas c,StaticLayout label,StaticLayout prefix,float cx,float top,float alpha,
                           boolean emphasis,boolean title,float cell){
        if(alpha<=0)return;
        float lift=18*(1-alpha),y=top+lift;
        float prefixH=prefix==null?0:prefix.getHeight()+9;
        float bottom=y+prefixH+label.getHeight()+30;
        int layer=c.saveLayerAlpha(cx-cell/2,y-12,cx+cell/2,bottom,Math.round(alpha*255));
        if(prefix!=null){drawText(c,prefix,cx,y);y+=prefixH;}
        if(emphasis){
            float w=Math.min(cell-24,Math.max(80,textWidth(label)+42));
            float h=label.getHeight()+7;
            // A short angled cyan ribbon around only the actual emphasized words.
            Path ribbon=new Path();ribbon.moveTo(cx-w/2+12,y-3);ribbon.lineTo(cx+w/2,y-3);
            ribbon.lineTo(cx+w/2-12,y+h);ribbon.lineTo(cx-w/2,y+h);ribbon.close();
            paint.setColor(HIGHLIGHT);c.drawPath(ribbon,paint);
        }
        drawText(c,label,cx,y);
        if(title){
            float w=Math.min(cell*.65f,textWidth(label)*.76f)*alpha;
            float yy=y+label.getHeight()+16;
            paint.setColor(CYAN);c.drawRoundRect(cx-w/2,yy,cx+w/2,yy+6,3,3,paint);
        }
        c.restoreToCount(layer);
    }
    private void drawArrow(Canvas c,float x,float y,float width,float progress){
        if(progress<=0||width<24)return;
        Path curve=new Path();curve.moveTo(x-width/2,y+7);
        float tip=Math.min(23,width*.40f);
        curve.quadTo(x-width*.12f,y-17,x+width/2-tip*.6f,y-3);
        PathMeasure measure=new PathMeasure(curve,false);Path reveal=new Path();
        measure.getSegment(0,measure.getLength()*progress,reveal,true);
        paint.setColor(CYAN);paint.setStrokeWidth(8);paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStyle(Paint.Style.STROKE);c.drawPath(reveal,paint);paint.setStyle(Paint.Style.FILL);
        if(progress>.8f){
            int alpha=Math.round(255*(progress-.8f)/.2f);
            paint.setAlpha(Math.min(255,alpha));
            Path head=new Path();head.moveTo(x+width/2,y-3);head.lineTo(x+width/2-tip,y-3-tip*.65f);
            head.lineTo(x+width/2-tip,y-3+tip*.65f);head.close();c.drawPath(head,paint);paint.setAlpha(255);
        }
    }
    /** Use all original source pieces in their original relative positions. Native
     * labels occupy a separate band and supplements can use only proven empty cells. */
    private void drawSourcePage(Canvas c,Sample4MotionPlan.Page page,LocalFinalEditPlan.Scene scene,long ms){
        int n=page.beats.size();
        Sample4ArtworkSlots.Bounds root=sourcePage.layout.canvas;
        List<Sample4ArtworkSlots.Part> parts=sourcePage.layout.parts;
        long scroll=Sample4PagePlan.scrollStart(scene);
        for(int i=0;i<parts.size();i++){
            Sample4ArtworkSlots.Part part=parts.get(i);
            float progress=sourceTimeline.reveals.get(i).progress(ms);
            if(progress<=0)continue;
            Sample4ArtworkSlots.Bounds q=part.bounds;
            RectF d=new RectF(artLeft+(q.l-root.l)*artScale,artTop+(q.t-root.t)*artScale,
                artLeft+(q.r-root.l)*artScale,artTop+(q.b-root.t)*artScale);
            Sample4AdaptiveArtwork.Illustration a=sourcePage.illustrations.get(i);
            if(a!=null)a.draw(c,d,progress,paint);
            else if(supplements.get(i)!=null){
                Sample4NativeSketch extra=supplements.get(i);
                float ew=Math.min(d.width()*.68f,d.height()*.68f*extra.aspect()),eh=ew/extra.aspect();
                extra.draw(c,new RectF(d.centerX()-ew/2,d.centerY()-eh/2,d.centerX()+ew/2,d.centerY()+eh/2),progress);
            }
        }
        for(int i=0;i<n;i++){
            Sample4MotionPlan.Beat b=page.beats.get(i);
            long at=sourceTimeline.labelAt[i];
            long fade=Sample4PagePlan.labelFadeMs(scroll,at);
            float alpha=Sample4PagePlan.ease((ms-at)/(float)fade);
            float cx=sourceLabelCenters[i],y=sourceLabelTops[i];
            c.save();
            c.scale(sourceLabelScales[i],sourceLabelScales[i],cx,y);
            drawLabel(c,labels.get(i),prefixes.get(i),cx,y,alpha,b.highlighted(),n==1&&!b.highlighted(),sourceLabelWidths[i]);
            c.restore();
        }
    }
    @Override public Bitmap getBitmap(long timeUs){
        long ms=(timeUs+timeOffsetUs)/1000L;
        int index=loaded;
        if(index<0||ms<plan.scenes.get(index).start||ms>=plan.scenes.get(index).end){
            int lo=0,hi=plan.scenes.size()-1;
            while(lo<hi){int mid=(lo+hi)/2;if(ms<plan.scenes.get(mid).end)hi=mid;else lo=mid+1;}
            index=lo;
        }
        if(index!=loaded)load(index);
        Canvas c=new Canvas(frame);
        paint.setAlpha(255);paint.setStyle(Paint.Style.FILL);c.drawBitmap(backdrop,0,0,paint);
        LocalFinalEditPlan.Scene scene=plan.scenes.get(index);
        float scroll=Sample4PagePlan.scroll(scene,ms);
        if(scroll>=1f)return frame;
        c.save();c.translate(-W*scroll,0);
        Sample4MotionPlan.Page page=pages.get(index);
        if(heading!=null)drawHeading(c,heading,W/2f,67,Sample4PagePlan.ease((ms-page.headingAt)/(float)Sample4PagePlan.labelFadeMs(Sample4PagePlan.scrollStart(scene),page.headingAt)));
        if(sourcePage!=null){
            drawSourcePage(c,page,scene,ms);c.restore();return frame;
        }
        int n=page.beats.size(),columns=Sample4PagePlan.layoutColumns(page.beats),rows=(n+columns-1)/columns;
        float cell=(W-88f)/columns;
        float bodyTop=bodyTop();
        float rowH=(H-bodyTop-56)/rows;
        float[] rowLabelHeights=new float[rows];
        for(int i=0;i<n;i++){
            StaticLayout prefix=prefixes.get(i);
            rowLabelHeights[i/columns]=Math.max(rowLabelHeights[i/columns],
                labels.get(i).getHeight()+(prefix==null?0:prefix.getHeight()+9));
        }
        for(int i=0;i<n;i++){
            Sample4MotionPlan.Beat beat=page.beats.get(i);
            if(ms<beat.start)continue;
            int row=i/columns,col=i%columns,count=Math.min(columns,n-row*columns);
            float cx=W/2f+(col-(count-1)/2f)*cell,y=bodyTop+rowH*row;
            StaticLayout label=labels.get(i),prefix=prefixes.get(i);
            Sample4NativeSketch sketch=sketches.get(i);
            float aspect=aspect(i);
            float baseline=Sample4PagePlan.rowBaseline(y,rowH,rowLabelHeights[row]);
            float maxW=Sample4PagePlan.iconWidth(n,cell),maxH=Sample4PagePlan.iconHeight(rowH,y,baseline);
            if(aspect>0){
                float iconW=Math.min(maxW,maxH*aspect);
                float iconH=iconW/aspect;
                float progress=Math.max(0,Math.min(1,(ms-beat.start)/(float)Math.max(1,beat.fillEnd-beat.start)));
                // The illustrations share a bottom alignment and use their real (trimmed) bounds.
                if(col>0&&aspect(i-1)>0){
                    // Use the real empty gap between the two artworks, never draw over either icon.
                    float previousW=Math.min(maxW,maxH*aspect(i-1));
                    float left=cx-cell+previousW/2+9,right=cx-iconW/2-9;
                    drawArrow(c,(left+right)/2,baseline-Math.min(iconH,maxH)*.45f,
                        Math.min(110,right-left),Sample4PagePlan.ease((ms-beat.start)/260f));
                }
                RectF dest=new RectF(cx-iconW/2,baseline-iconH,cx+iconW/2,baseline);
                sketch.draw(c,dest,progress);
            }
            long labelFade=Sample4PagePlan.labelFadeMs(Sample4PagePlan.scrollStart(scene),beat.labelAt);
            float alpha=Sample4PagePlan.ease((ms-beat.labelAt)/(float)labelFade);
            float labelHeight=label.getHeight()+(prefix==null?0:prefix.getHeight()+9);
            float top=aspect<=0?y+(rowH-labelHeight)/2f:baseline+Math.min(22,rowH*.035f);
            // Preserve every complete native glyph and keep the labels inside their own cells.
            top=Math.min(top,y+rowH-labelHeight-35);
            drawLabel(c,label,prefix,cx,top,alpha,beat.highlighted(),n==1&&!beat.highlighted(),cell);
        }
        c.restore();return frame;
    }
    @Override public void release()throws VideoFrameProcessingException{
        try{super.release();}finally{clearSourceArt();if(!frame.isRecycled())frame.recycle();if(!backdrop.isRecycled())backdrop.recycle();}
    }
}


