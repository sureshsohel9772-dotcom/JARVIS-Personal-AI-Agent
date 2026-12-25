package com.jarvis.ai;

import java.util.*;

/** One immutable, source-part clock, shared by the image renderer and the audio mixer.
 * Speech cues remain pause-assisted estimates, not recognized word timestamps. */
final class Sample4SourceTimeline {
    static final class Reveal {
        final long start,end,fillAt;
        Reveal(long s,long e){
            this(s,e,false);
        }
        Reveal(long s,long e,boolean allowImmediate){
            start=s;
            end=allowImmediate?Math.max(s,e):Math.max(s+1,e);
            fillAt=start+Math.round((end-start)*Sample4PagePlan.TRACE_FRACTION);
        }
        float progress(long ms){
            if(ms<start)return 0f;
            if(ms>=end)return 1f;
            return Math.max(0.02f,(ms-start)/(float)(end-start));
        }
    }
    final List<Reveal> reveals;
    final long[] labelAt;
    final Sample4ArtworkSlots.SourceLayout layout;
    private Sample4SourceTimeline(Sample4ArtworkSlots.SourceLayout l,List<Reveal> r,long[] labels){
        layout=l;reveals=Collections.unmodifiableList(r);labelAt=labels;
    }
    Sample4SourceTimeline withAdjustedReveals(List<Reveal> adjustedReveals, long[] adjustedLabels) {
        return new Sample4SourceTimeline(layout, new ArrayList<>(adjustedReveals), adjustedLabels.clone());
    }
    static Sample4SourceTimeline create(LocalFinalEditPlan.Scene scene,Sample4MotionPlan.Page page,Sample4ArtworkSlots.SourceLayout layout){
        return create(scene,page,layout,false);
    }
    static Sample4SourceTimeline create(LocalFinalEditPlan.Scene scene,Sample4MotionPlan.Page page,Sample4ArtworkSlots.SourceLayout layout,boolean isFinalScene){
        int n=page.beats.size();
        long authEnd=Sample4PagePlan.authoritativeSpeechEnd(scene,page);
        long scroll=Sample4PagePlan.scrollStart(scene,isFinalScene,authEnd);
        long lateFrame=Math.max(scene.start,Sample4PagePlan.lastPreScrollFrameMs(scroll));
        List<Reveal> result=new ArrayList<>(Collections.nCopies(layout.parts.size(),null));
        long[] labels=new long[n];
        for(int b=0;b<n;b++){
            Sample4MotionPlan.Beat beat=page.beats.get(b);
            List<Integer> indices=new ArrayList<>();
            for(int k=0;k<layout.parts.size();k++)if(layout.parts.get(k).beat==b)indices.add(k);
            long beatStart=Math.max(scene.start,Math.min(beat.start,lateFrame));
            long next=b+1<n?Math.min(lateFrame,page.beats.get(b+1).start):scroll;
            // Reserve a final readable hold where possible and divide the actual
            // spoken phrase interval among its source components, avoiding premature clustering.
            if(beat.usesVoskTiming()){
                long phraseWindow=Math.max(beat.phraseEnd+120L,beatStart+Math.max(240L,indices.size()*260L));
                next=Math.min(next,Math.max(beatStart,phraseWindow));
            }else if(scene.clock!=null){
                long phraseWindow=Math.max(beat.phraseEnd+120,beatStart+Math.max(240,indices.size()*220L));
                next=Math.min(next,phraseWindow);
            }
            long span=Math.max(0L,next-beatStart);
            long reserve=beat.usesVoskTiming()
                ? Math.min(b==n-1?(isFinalScene?180:220):90,Math.max(0,span/6))
                : Math.min(b==n-1?(isFinalScene?180:420):160,Math.max(0,span/6));
            long frameRoom=Math.max(0L,lateFrame-beatStart);
            long available=Math.min(Math.max(0L,span-reserve),frameRoom);
            for(int j=0;j<indices.size();j++){
                long start=beatStart+(indices.isEmpty()?0L:(available*j/indices.size()));
                long slotEnd=beatStart+(indices.isEmpty()?0L:(available*(j+1)/indices.size()));
                long slot=Math.max(0L,slotEnd-start);
                long duration=Math.min(beat.usesVoskTiming()?820:720,Math.max(0L,slot-Math.min(90,slot/7)));
                long safeEnd=Math.min(lateFrame,start+duration);
                result.set(indices.get(j),new Reveal(start,safeEnd,true));
            }
            if(beat.usesVoskTiming()){
                // Single authoritative scheduler (V1020/V1021): icon and Hindi text reveal at the exact same cue frame.
                labels[b]=Math.min(lateFrame,Math.max(scene.start,beat.labelAt));
            }else{
                long latest=Math.min(lateFrame,Sample4PagePlan.labelLatest(scroll,beatStart));
                labels[b]=Math.max(beatStart,Math.min(latest,beat.labelAt));
                if(!indices.isEmpty()){
                    Reveal first=result.get(indices.get(0));
                    labels[b]=Math.min(latest,Math.max(first.start+Math.min(80,(first.end-first.start)/3),labels[b]));
                }
            }
        }
        return new Sample4SourceTimeline(layout,result,labels);
    }

    /** Source geometry is the only anchor. A phrase with no independent raster
     * (e.g. CCTV + installation sharing the technician image) stays in the same
     * label column as its preceding source, not as a floating middle column. */
    static final class LabelGroup {
        final List<Integer> beats=new ArrayList<>();
        int left,right,bottom;
        LabelGroup(int l,int r,int b){left=l;right=r;bottom=b;}
        float center(){return (left+right)/2f;}
        void merge(LabelGroup other){
            left=Math.min(left,other.left);right=Math.max(right,other.right);
            bottom=Math.max(bottom,other.bottom);beats.addAll(other.beats);
            Collections.sort(beats);
        }
    }
    List<LabelGroup> labelGroups(Sample4MotionPlan.Page page){
        int n=labelAt.length;
        LabelGroup[] byBeat=new LabelGroup[n];
        for(Sample4ArtworkSlots.Part p:layout.parts){
            if(p.supplement&&page.beats.get(p.beat).icon==null)continue;
            Sample4ArtworkSlots.Bounds q=p.bounds;
            LabelGroup g=byBeat[p.beat];
            if(g==null)byBeat[p.beat]=new LabelGroup(q.l,q.r,q.b);
            else{g.left=Math.min(g.left,q.l);g.right=Math.max(g.right,q.r);g.bottom=Math.max(g.bottom,q.b);}
        }
        List<LabelGroup> groups=new ArrayList<>();
        for(int i=0;i<n;i++)if(byBeat[i]!=null)groups.add(byBeat[i]);
        if(groups.isEmpty()){
            LabelGroup g=new LabelGroup(layout.canvas.l,layout.canvas.r,layout.canvas.b);
            groups.add(g);for(int i=0;i<n;i++)g.beats.add(i);return groups;
        }
        LabelGroup previous=null;
        for(int i=0;i<n;i++){
            if(byBeat[i]!=null)previous=byBeat[i];
            LabelGroup owner=previous;
            if(owner==null)for(int j=i+1;j<n;j++)if(byBeat[j]!=null){owner=byBeat[j];break;}
            owner.beats.add(i);
        }
        groups.sort(Comparator.comparingDouble(LabelGroup::center));
        // Vertically stacked source cells may share the same horizontal region.
        // Consolidate overlapping columns to ensure a lower label cannot cover artwork.
        for(int i=1;i<groups.size();){
            LabelGroup a=groups.get(i-1),b=groups.get(i);
            if(a.right>b.left||b.center()-a.center()<layout.canvas.width()*.055f){
                a.merge(b);groups.remove(i);
            }else i++;
        }
        return groups;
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
