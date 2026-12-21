package com.jarvis.ai;

import java.util.*;

/** One immutable, source-part clock, shared by the image renderer and the audio mixer.
 * Speech cues remain pause-assisted estimates, not recognized word timestamps. */
final class Sample4SourceTimeline {
    static final class Reveal {
        final long start,end,fillAt;
        Reveal(long s,long e){
            start=s;end=Math.max(s+1,e);
            fillAt=start+Math.round((end-start)*Sample4PagePlan.TRACE_FRACTION);
        }
        float progress(long ms){return Math.max(0f,Math.min(1f,(ms-start)/(float)(end-start)));}
    }
    final List<Reveal> reveals;
    final long[] labelAt;
    final Sample4ArtworkSlots.SourceLayout layout;
    private Sample4SourceTimeline(Sample4ArtworkSlots.SourceLayout l,List<Reveal> r,long[] labels){
        layout=l;reveals=Collections.unmodifiableList(r);labelAt=labels;
    }
    static Sample4SourceTimeline create(LocalFinalEditPlan.Scene scene,Sample4MotionPlan.Page page,Sample4ArtworkSlots.SourceLayout layout){
        int n=page.beats.size();long scroll=Sample4PagePlan.scrollStart(scene);
        List<Reveal> result=new ArrayList<>(Collections.nCopies(layout.parts.size(),null));
        long[] labels=new long[n];
        for(int b=0;b<n;b++){
            Sample4MotionPlan.Beat beat=page.beats.get(b);
            List<Integer> indices=new ArrayList<>();
            for(int k=0;k<layout.parts.size();k++)if(layout.parts.get(k).beat==b)indices.add(k);
            long next=b+1<n?page.beats.get(b+1).start:scroll;
            // Reserve a final readable hold where possible and divide the actual
            // phrase interval among its source components, rather than starting
            // every component within the same first 180ms.
            long span=Math.max(1,next-beat.start);
            long reserve=Math.min(b==n-1?420:160,Math.max(0,span/6));
            long available=Math.max(1,span-reserve);
            for(int j=0;j<indices.size();j++){
                long start=beat.start+(available*j/indices.size());
                long slotEnd=beat.start+(available*(j+1)/indices.size());
                long slot=Math.max(1,slotEnd-start);
                long duration=Math.min(1050,Math.max(1,slot-Math.min(110,slot/7)));
                result.set(indices.get(j),new Reveal(start,Math.min(scroll,start+duration)));
            }
            labels[b]=Math.max(beat.start,Math.min(scroll-1,beat.labelAt));
            if(!indices.isEmpty()){
                Reveal first=result.get(indices.get(0));
                labels[b]=Math.min(scroll-1,Math.max(first.start+Math.min(100,(first.end-first.start)/3),labels[b]));
            }
        }
        return new Sample4SourceTimeline(layout,result,labels);
    }

    /** Anchor labels to actual projected artwork. Missing/connected groups are
     * placed between anchors; monotone, bounded centres leave room for text. */
    float[] labelCenters(int first,int count,float artLeft,float scale,float frameWidth){
        float[] c=new float[count];
        float[] left=new float[count],right=new float[count];
        Arrays.fill(left,Float.POSITIVE_INFINITY);Arrays.fill(right,Float.NEGATIVE_INFINITY);
        for(Sample4ArtworkSlots.Part p:layout.parts){
            int i=p.beat-first;if(i<0||i>=count)continue;
            left[i]=Math.min(left[i],artLeft+(p.bounds.l-layout.canvas.l)*scale);
            right[i]=Math.max(right[i],artLeft+(p.bounds.r-layout.canvas.l)*scale);
        }
        float margin=52f,usable=frameWidth-2*margin;
        float gap=Math.min(usable/count,Math.max(100,usable/count*.66f));
        for(int i=0;i<count;i++)c[i]=Float.isFinite(left[i])?(left[i]+right[i])/2f:margin+usable*(i+.5f)/count;
        if(count==1){c[0]=frameWidth/2f;return c;}
        for(int i=0;i<count;i++){
            float lo=margin+gap/2+i*gap,hi=frameWidth-margin-gap/2-(count-1-i)*gap;
            c[i]=Math.max(lo,Math.min(hi,c[i]));
            if(i>0)c[i]=Math.max(c[i],c[i-1]+gap);
        }
        return c;
    }
}
