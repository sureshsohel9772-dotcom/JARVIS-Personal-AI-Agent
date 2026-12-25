package com.jarvis.ai;

import android.graphics.*;
import com.google.android.gms.tasks.Tasks;
import com.google.mlkit.vision.common.InputImage;
import com.google.mlkit.vision.text.TextRecognition;
import com.google.mlkit.vision.text.TextRecognizer;
import com.google.mlkit.vision.text.devanagari.DevanagariTextRecognizerOptions;
import com.google.mlkit.vision.text.latin.TextRecognizerOptions;
import java.io.*;
import java.util.*;
import java.util.concurrent.TimeUnit;

/** Verified, text-free source illustrations, preferred over generic vector fallbacks.
 * Source pixels are not taken from Flow. Native labels are always rendered separately.
 * OCR is advisory; unequal artwork geometry and OCR signals never trigger generic substitution. */
final class Sample4AdaptiveArtwork {
    static final class Prepared {
        final Set<Integer> accepted,rejected;
        final Map<Integer,String> ocrWarnings;
        final Map<Integer,Sample4SourceTimeline> timelines;
        final List<File> effectiveImages;
        final List<Sample4ImageNormalizer.NormalizationMeta> normalizations;
        final Map<Integer,Sample4EmbeddedTextHandler.HandlingResult> embeddedResults;
        Prepared(Set<Integer> a,Set<Integer> r,Map<Integer,String> warnings,Map<Integer,Sample4SourceTimeline> clocks){
            this(a,r,warnings,clocks,Collections.emptyList(),Collections.emptyList(),Collections.emptyMap());
        }
        Prepared(Set<Integer> a,Set<Integer> r,Map<Integer,String> warnings,Map<Integer,Sample4SourceTimeline> clocks,
                 List<File> effective,List<Sample4ImageNormalizer.NormalizationMeta> metas){
            this(a,r,warnings,clocks,effective,metas,Collections.emptyMap());
        }
        Prepared(Set<Integer> a,Set<Integer> r,Map<Integer,String> warnings,Map<Integer,Sample4SourceTimeline> clocks,
                 List<File> effective,List<Sample4ImageNormalizer.NormalizationMeta> metas,
                 Map<Integer,Sample4EmbeddedTextHandler.HandlingResult> embedded){
            accepted=Collections.unmodifiableSet(new HashSet<>(a));
            rejected=Collections.unmodifiableSet(new HashSet<>(r));
            ocrWarnings=Collections.unmodifiableMap(new TreeMap<>(warnings));
            timelines=Collections.unmodifiableMap(new TreeMap<>(clocks));
            effectiveImages=Collections.unmodifiableList(new ArrayList<>(effective));
            normalizations=Collections.unmodifiableList(new ArrayList<>(metas));
            embeddedResults=Collections.unmodifiableMap(new TreeMap<>(embedded));
        }
    }
    private static Bitmap decode(File f)throws IOException{
        return Sample4ImageNormalizer.decodeNormalizedInMemory(f,1800);
    }
    private static int[] pixels(Bitmap b){
        int[] p=new int[b.getWidth()*b.getHeight()];
        b.getPixels(p,0,b.getWidth(),0,0,b.getWidth(),b.getHeight());return p;
    }
    static Prepared prepare(List<File> images,List<String> scripts,LocalFinalEditPlan plan,LocalFinalVideoService.Cancellation cancel)throws InterruptedException,IOException{
        return prepare(images,scripts,plan,null,cancel,null);
    }
    static Prepared prepare(List<File> images,List<String> scripts,LocalFinalEditPlan plan,File derivativeDir,
                            LocalFinalVideoService.Cancellation cancel,LocalFinalVideoService.Progress progress)throws InterruptedException,IOException{
        return prepare(images,scripts,plan,derivativeDir,cancel,progress,Collections.emptyMap(),Collections.emptyMap());
    }
    static Prepared prepare(List<File> images,List<String> scripts,LocalFinalEditPlan plan,File derivativeDir,
                            LocalFinalVideoService.Cancellation cancel,LocalFinalVideoService.Progress progress,
                            Map<Integer,Map<String,Sample4WordSyncPlan.AlignedSpan>> wordAlignments,
                            Map<Integer,List<Sample4WordAlignmentStore.AlignedWordEntry>> orderedWords)throws InterruptedException,IOException{
        Set<Integer> accepted=new HashSet<>(),rejected=new HashSet<>();
        Map<Integer,String> warnings=new TreeMap<>();
        Map<Integer,Sample4SourceTimeline> clocks=new TreeMap<>();
        List<File> effective=new ArrayList<>(scripts.size());
        List<Sample4ImageNormalizer.NormalizationMeta> metas=new ArrayList<>(scripts.size());
        Map<Integer,Sample4EmbeddedTextHandler.HandlingResult> embeddedMap=new TreeMap<>();
        TextRecognizer hindi=null,latin=null;
        try{
            int total=scripts.size();
            for(int i=0;i<total;i++){
                LocalFinalVideoService.check(cancel);
                File original=images.get(i);
                LocalFinalEditPlan.Scene scene=plan.scenes.get(i);
                int sceneNum=scene.number;
                boolean isFinal=i==total-1;
                Map<String,Sample4WordSyncPlan.AlignedSpan> sw=wordAlignments!=null?wordAlignments.get(sceneNum):null;
                List<Sample4WordAlignmentStore.AlignedWordEntry> ow=orderedWords!=null?orderedWords.get(sceneNum):null;
                Sample4MotionPlan.Page p=Sample4MotionPlan.create(scene,scripts.get(i),sw,ow,isFinal);
                if(!Sample4ArtworkSlots.needsArtwork(p)){
                    effective.add(original);
                    continue;
                }
                Sample4ImageNormalizer.NormalizationMeta meta=null;
                Bitmap b=null;
                try{
                    meta=Sample4ImageNormalizer.normalizeIfNeeded(original,sceneNum,derivativeDir);
                    metas.add(meta);
                    File sceneEffective=meta.effectiveFile;
                    if(progress!=null){
                        String verb=meta.wasNormalized()?"SAMPLE4_NORMALIZING_SCENE_":"SAMPLE4_CHECKING_SCENE_";
                        progress.report(verb+sceneNum+"_OF_"+total+"_"+meta.origDims()+"_TO_"+meta.normDims()+"_"+meta.status);
                    }
                    b=decode(meta.effectiveFile);
                    int[] data=pixels(b);
                    Sample4ArtworkSlots.SourceLayout layout=Sample4ArtworkSlots.sourceLayout(data,b.getWidth(),b.getHeight(),p.beats.size());
                    if(!Sample4ArtworkSlots.coversSource(data,b.getWidth(),b.getHeight(),layout))
                        throw new IOException("SAMPLE4_ARTWORK_EMPTY_GROUP: Scene "+sceneNum+" missing usable artwork; source retained ("+meta.origDims()+" -> "+meta.normDims()+", "+meta.status+")");
                    String warning;
                    List<Sample4EmbeddedTextHandler.TextRegion> regions=Collections.emptyList();
                    try{
                        if(hindi==null)hindi=TextRecognition.getClient(new DevanagariTextRecognizerOptions.Builder().build());
                        if(latin==null)latin=TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS);
                        InputImage input=InputImage.fromBitmap(b,0);
                        com.google.mlkit.vision.text.Text ht=Tasks.await(hindi.process(input),15,TimeUnit.SECONDS);
                        LocalFinalVideoService.check(cancel);
                        com.google.mlkit.vision.text.Text lt=Tasks.await(latin.process(input),15,TimeUnit.SECONDS);
                        String a=ht.getText(),c=lt.getText();
                        warning=Sample4RecoveryPlan.artworkOcrAdvisory(a,c,true);
                        regions=Sample4EmbeddedTextHandler.fromMlKit(ht,lt);
                    }catch(InterruptedException interrupted){throw interrupted;}
                    catch(Exception unavailable){
                        LocalFinalVideoService.check(cancel);
                        warning=Sample4RecoveryPlan.artworkOcrAdvisory(null,null,false);
                    }
                    LocalFinalVideoService.check(cancel);
                    Sample4EmbeddedTextHandler.HandlingResult handled=Sample4EmbeddedTextHandler.analyzeAndClean(
                        sceneNum,sceneEffective,b,data,regions,warning,derivativeDir
                    );
                    embeddedMap.put(sceneNum,handled);
                    if(Sample4EmbeddedTextHandler.ACTION_SAFE_MARGIN_CLEANED.equals(handled.action)
                        &&handled.effectiveFile!=null&&handled.effectiveFile.isFile()){
                        // Recompute layout on the cleaned derivative so artwork centers cleanly.
                        Bitmap cb=null;
                        try{
                            cb=decode(handled.effectiveFile);
                            int[] cpx=pixels(cb);
                            Sample4ArtworkSlots.SourceLayout clayout=Sample4ArtworkSlots.sourceLayout(cpx,cb.getWidth(),cb.getHeight(),p.beats.size());
                            if(Sample4ArtworkSlots.coversSource(cpx,cb.getWidth(),cb.getHeight(),clayout)){
                                sceneEffective=handled.effectiveFile;
                                layout=clayout;
                            }
                        }catch(IOException ignored){}finally{if(cb!=null)cb.recycle();}
                    }
                    effective.add(sceneEffective);
                    if(!warning.isEmpty())warnings.put(sceneNum,warning);
                    clocks.put(sceneNum,Sample4SourceTimeline.create(scene,p,layout,isFinal));
                    accepted.add(sceneNum);
                }catch(InterruptedException e){throw e;}
                catch(IOException e){
                    if(meta!=null&&(e.getMessage()==null||!e.getMessage().contains("Scene "+sceneNum))){
                        throw new IOException("Scene "+sceneNum+" ("+meta.origDims()+", exif="+meta.exifOrientation+", fmt="+meta.format+", "+meta.status+"): "+e.getMessage(),e);
                    }
                    throw e;
                }
                catch(Exception e){
                    String info=meta!=null?" ("+meta.origDims()+", exif="+meta.exifOrientation+", fmt="+meta.format+", "+meta.status+")":"";
                    throw new IOException("Scene "+sceneNum+info+" source verification failed; retry without replacing artwork",e);
                }
                finally{if(b!=null)b.recycle();}
            }
        }finally{if(hindi!=null)hindi.close();if(latin!=null)latin.close();}
        LocalFinalVideoService.check(cancel);
        return new Prepared(accepted,rejected,warnings,clocks,effective,metas,embeddedMap);
    }
    static final class PageArtwork {
        final Sample4ArtworkSlots.SourceLayout layout;
        final List<Illustration> illustrations;
        PageArtwork(Sample4ArtworkSlots.SourceLayout l,List<Illustration> a){layout=l;illustrations=a;}
        void recycle(){for(Illustration a:illustrations)if(a!=null)a.recycle();}
    }
    /** Only the current page's original raster assets are retained in memory. */
    static PageArtwork load(File file,Sample4MotionPlan.Page page)throws IOException{
        return load(file,page,null);
    }
    static PageArtwork load(File file,Sample4MotionPlan.Page page,Sample4SourceTimeline timeline)throws IOException{
        Bitmap b=decode(file);
        List<Illustration> result=new ArrayList<>();
        try{
            int w=b.getWidth(),h=b.getHeight();int[] pixels=pixels(b);
            Sample4ArtworkSlots.SourceLayout layout=timeline==null?Sample4ArtworkSlots.sourceLayout(pixels,w,h,page.beats.size()):timeline.layout;
            if(!Sample4ArtworkSlots.coversSource(pixels,w,h,layout))throw new IOException("Source coverage changed");
            for(Sample4ArtworkSlots.Part part:layout.parts){
                if(part.supplement){result.add(null);continue;}
                Sample4ArtworkSlots.Bounds q=part.bounds;
                int cw=q.width(),ch=q.height();
                int[] color=new int[cw*ch],line=new int[cw*ch];
                for(int y=0;y<ch;y++)for(int x=0;x<cw;x++){
                    int src=pixels[(q.t+y)*w+q.l+x],idx=y*cw+x;
                    if(Sample4ArtworkSlots.whiteEnough(src))continue;
                    color[idx]=src;
                    int lum=luma(src);
                    int gx=Math.abs(luma(pixels[(q.t+y)*w+Math.min(w-1,q.l+x+1)])-luma(pixels[(q.t+y)*w+Math.max(0,q.l+x-1)]));
                    int gy=Math.abs(luma(pixels[Math.min(h-1,q.t+y+1)*w+q.l+x])-luma(pixels[Math.max(0,q.t+y-1)*w+q.l+x]));
                    // V1019/V1022 crisp Navy #15365B contour layer: solid opaque ink for real strokes & cyan accents, clean white canvas.
                    int cr=(src>>>16)&255, cb=src&255;
                    boolean cyanStroke=(cb-cr)>=24&&cb>=125&&lum<218;
                    if(lum<160||gx+gy>42||cyanStroke){
                        int strokeAlpha=lum<115?255:Math.min(255,Math.max(220,Math.max((215-lum)*4,(gx+gy)*3)));
                        line[idx]=(strokeAlpha<<24)|0x0015365B;
                    }
                }
                Bitmap filled=Bitmap.createBitmap(color,cw,ch,Bitmap.Config.ARGB_8888);
                Bitmap outline=null;
                try{outline=Bitmap.createBitmap(line,cw,ch,Bitmap.Config.ARGB_8888);result.add(new Illustration(outline,filled));}
                catch(RuntimeException e){filled.recycle();if(outline!=null)outline.recycle();throw e;}
            }
            return new PageArtwork(layout,result);
        }catch(IOException|RuntimeException e){
            for(Illustration art:result)if(art!=null)art.recycle();
            throw e;
        }finally{b.recycle();}
    }
    private static int luma(int c){return (((c>>>16)&255)*77+((c>>>8)&255)*150+(c&255)*29)>>8;}
    static final class Illustration {
        final Bitmap outline,filled;
        private static final PorterDuffXfermode MASK_MODE=new PorterDuffXfermode(PorterDuff.Mode.DST_IN);
        private final Paint maskPaint=new Paint(Paint.ANTI_ALIAS_FLAG);
        Illustration(Bitmap a,Bitmap b){outline=a;filled=b;}
        float aspect(){return filled.getWidth()/(float)filled.getHeight();}
        void draw(Canvas c,RectF d,float q,Paint p){
            draw(c,d,q,p,false);
        }
        void draw(Canvas c,RectF d,float q,Paint p,boolean deterministicFallback){
            if(q<=0)return;
            p.setAlpha(255);p.setStyle(Paint.Style.FILL);
            // V1019: Progressive crisp Navy #15365B stroke trace reveal first (0..TRACE_FRACTION),
            // then smooth reveal of exact original cyan/light-blue fills. Zero distortion or harsh clipping.
            // V1022: On bounded recovery retry (deterministicFallback=true), skip saveLayer/DST_IN masking
            // so original illustration, crisp outlines and fills render deterministically at exact cue timing.
            float scale=Sample4PagePlan.popScale(q);
            float alpha=Sample4PagePlan.popOpacity(q),fill=Sample4PagePlan.popFill(q);
            float dx=d.width()*(1-scale)/2f,dy=d.height()*(1-scale)/2f;
            RectF pop=new RectF(d.left+dx,d.top+dy,d.right-dx,d.bottom-dy);
            if(deterministicFallback){
                int baseAlpha=Math.min(255,Math.max(180,Math.round(255*alpha)));
                p.setAlpha(baseAlpha);
                c.drawBitmap(outline,null,pop,p);
                p.setAlpha(Math.min(255,Math.max(Math.round(255*fill),Math.round(255*Math.min(1f,q*1.5f)))));
                c.drawBitmap(filled,null,pop,p);
                p.setAlpha(255);
                return;
            }
            if(fill<1){
                int outlineAlpha=Math.min(255,Math.round(255*alpha*(1-fill*0.88f)));
                p.setAlpha(outlineAlpha);
                float traceP=Math.max(0f,Math.min(1f,q/Math.max(0.05f,Sample4PagePlan.TRACE_FRACTION)));
                if(traceP<0.995f&&pop.width()>4f&&pop.height()>4f){
                    float sweep=Sample4PagePlan.easeOutCubic(traceP);
                    float feather=Math.max(24f,pop.width()*0.20f);
                    float front=pop.left+(pop.width()+feather)*sweep;
                    int saved=c.saveLayer(pop,null);
                    c.drawBitmap(outline,null,pop,p);
                    maskPaint.setXfermode(MASK_MODE);
                    maskPaint.setShader(new LinearGradient(
                        front-feather,pop.top,front,pop.top+pop.height()*0.22f,
                        Color.WHITE,Color.TRANSPARENT,Shader.TileMode.CLAMP));
                    c.drawRect(pop,maskPaint);
                    maskPaint.setShader(null);
                    maskPaint.setXfermode(null);
                    c.restoreToCount(saved);
                }else{
                    c.drawBitmap(outline,null,pop,p);
                }
            }
            if(fill>0){
                p.setAlpha(Math.min(255,Math.round(255*fill)));
                c.drawBitmap(filled,null,pop,p);
            }
            p.setAlpha(255);
        }
        void recycle(){outline.recycle();filled.recycle();}
    }
    private Sample4AdaptiveArtwork(){}
}

