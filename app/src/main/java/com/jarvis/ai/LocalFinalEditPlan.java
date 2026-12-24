package com.jarvis.ai;

import java.util.*;
/** Estimates scene/caption timing from the exact script and measured narration length. */
final class LocalFinalEditPlan {
    static final class Scene {
        final long start,end,source; final int number; final Sample4NarrationClock clock;
        Scene(int n,long s,long e,long d){this(n,s,e,d,null);}
        Scene(int n,long s,long e,long d,Sample4NarrationClock c){number=n;start=s;end=e;source=d;clock=c;}
        long phraseTime(double fraction){return clock==null?start+Math.round((end-start)*fraction):clock.phraseTime(start,end,fraction);}
        long phraseOnset(double fraction){return clock==null?phraseTime(fraction):clock.phraseOnset(start,end,fraction);}
        long speechStart(){return clock==null?start:clock.speechStart(start,end);}
        long speechEnd(){return clock==null?end:clock.speechEnd(start,end);}
        float speed(){return source/(float)(end-start);}
    }
    static final class Cue {
        final long start,end;final String text;
        Cue(long s,long e,String t){start=s;end=e;text=t;}
    }
    final long duration;
    boolean pauseAssisted;
    final List<Scene> scenes=new ArrayList<>();
    final List<Cue> cues=new ArrayList<>();
    private LocalFinalEditPlan(long d){duration=d;}
    static String normalize(String s){return s==null?"":s.trim().replaceAll("\\s+"," ");}
    static int weight(String s){return Math.max(1,normalize(s).replace(" ","").length());}
    static List<String> chunks(String s){
        List<String> a=new ArrayList<>();StringBuilder b=new StringBuilder();
        for(String w:normalize(s).split(" ")){
            if(b.length()>0&&b.length()+1+w.length()>62){a.add(b.toString());b.setLength(0);}
            if(b.length()>0)b.append(' ');b.append(w);
        }
        if(b.length()>0)a.add(b.toString());return a;
    }
    static LocalFinalEditPlan create(List<String> scripts,List<Long> lengths,long duration){
        return create(scripts,lengths,duration,null);
    }
    static LocalFinalEditPlan createNative(List<String> scripts,long duration,Sample4NarrationClock clock){
        return create(scripts,null,duration,clock);
    }
    static LocalFinalEditPlan create(List<String> scripts,List<Long> lengths,long duration,Sample4NarrationClock clock){
        if(scripts.isEmpty()||(lengths!=null&&scripts.size()!=lengths.size())||duration<scripts.size()*250L)
            throw new IllegalArgumentException("Invalid narration timeline");
        LocalFinalEditPlan p=new LocalFinalEditPlan(duration);
        if(clock!=null&&!clock.usable())clock=null;
        p.pauseAssisted=clock!=null;
        double total=0,used=0;long start=0;
        double[] sceneWeights=new double[scripts.size()];
        for(int i=0;i<scripts.size();i++){
            String s=scripts.get(i);
            if(normalize(s).isEmpty())throw new IllegalArgumentException("Missing scene script");
            sceneWeights[i]=Math.max(1,Sample4MotionPlan.speechWeight(s));total+=sceneWeights[i];
        }
        long[] aligned=clock!=null&&lengths==null?clock.alignedBoundaries(sceneWeights,duration):null;
        for(int i=0;i<scripts.size();i++){
            String s=scripts.get(i);used+=Math.max(1,Sample4MotionPlan.speechWeight(s));
            long end=i==scripts.size()-1?duration:Math.round(duration*used/(double)total);
            if(aligned!=null)end=aligned[i+1];
            else if(clock!=null&&i<scripts.size()-1){
                long nextMin=Math.min(300,Math.max(100,(duration-end)/(scripts.size()-1-i)));
                long lo=Math.max(start+Math.min(300,Math.max(80,(end-start)/2)),end-500);
                long hi=Math.min(duration-nextMin*(scripts.size()-1-i),end+500);
                if(lo<=hi)end=clock.sceneBoundary(end,lo,hi);
            }
            // Every native scene needs a minimum visual clock interval, even
            // when a very short script phrase receives almost no active speech.
            if(lengths==null&&i<scripts.size()-1)
                end=Math.max(start+250,Math.min(end,duration-250L*(scripts.size()-1-i)));
            if(end<=start||(lengths!=null&&lengths.get(i)<=0))throw new IllegalArgumentException("Empty scene duration");
            Scene scene=new Scene(i+1,start,end,lengths==null?end-start:lengths.get(i),clock);
            if(scene.speed()<.08f||scene.speed()>12f)throw new IllegalArgumentException("Scene "+(i+1)+" narration length differs too much");
            p.scenes.add(scene);
            List<String> parts=chunks(s);long weights=0,done=0,begin=start;
            for(String c:parts)weights+=weight(c);
            for(int j=0;j<parts.size();j++){
                String c=parts.get(j);done+=weight(c);
                long finish=j==parts.size()-1?end:start+Math.round((end-start)*done/(double)weights);
                if(finish<=begin)throw new IllegalArgumentException("Caption too short");
                p.cues.add(new Cue(begin,finish,c));begin=finish;
            }
            start=end;
        }return p;
    }

    /**
     * Builds a timeline for a subset or ordered list of scenes while strictly preserving:
     * 1. Each scene's original sceneNumber (e.g., 1, 30, 65, 100, 133 — never re-indexed to 1..5).
     * 2. Each scene's exact measured audio duration (cumulative start/end — never re-weighted).
     * The acoustic clock, when usable, is used strictly for intra-scene phrase/pause timing.
     */
    static LocalFinalEditPlan createWithExactSegments(
        List<Integer> sceneNumbers,
        List<String> scripts,
        List<Long> exactDurationsMs,
        Sample4NarrationClock clock
    ){
        if(sceneNumbers==null||scripts==null||exactDurationsMs==null
            ||scripts.isEmpty()||sceneNumbers.size()!=scripts.size()||exactDurationsMs.size()!=scripts.size())
            throw new IllegalArgumentException("Invalid exact segment timeline");
        long total=0L;
        for(int i=0;i<scripts.size();i++){
            Integer num=sceneNumbers.get(i);
            Long dur=exactDurationsMs.get(i);
            if(num==null||num<1)throw new IllegalArgumentException("Invalid original scene number at index "+i);
            if(dur==null||dur<=0L)throw new IllegalArgumentException("Empty segment duration for Scene "+num);
            if(normalize(scripts.get(i)).isEmpty())throw new IllegalArgumentException("Missing scene script for Scene "+num);
            total+=dur;
        }
        LocalFinalEditPlan p=new LocalFinalEditPlan(total);
        if(clock!=null&&!clock.usable())clock=null;
        p.pauseAssisted=clock!=null;
        long start=0L;
        for(int i=0;i<scripts.size();i++){
            int num=sceneNumbers.get(i);
            String s=scripts.get(i);
            long dur=exactDurationsMs.get(i);
            long end=start+dur;
            p.scenes.add(new Scene(num,start,end,dur,clock));
            List<String> parts=chunks(s);
            long weights=0,done=0,begin=start;
            for(String c:parts)weights+=weight(c);
            for(int j=0;j<parts.size();j++){
                String c=parts.get(j);done+=weight(c);
                long finish=j==parts.size()-1?end:start+Math.round(dur*done/(double)Math.max(1L,weights));
                if(finish<=begin)finish=Math.min(end,begin+1L);
                if(finish>begin)p.cues.add(new Cue(begin,finish,c));
                begin=finish;
            }
            start=end;
        }
        return p;
    }

    /** Snaps a duration in milliseconds to the nearest exact 30 FPS frame count boundary (<=16.7ms delta). */
    static long snapFrames30Fps(long durationMs){
        if(durationMs<=0L)return 0L;
        return Math.max(1L,Math.round(durationMs*30.0/1000.0));
    }
    static long frameGridDurationUs(long frames30){
        return Math.max(1L,frames30)*1_000_000L/30L;
    }
    static long frameGridDurationMs(long frames30){
        return Math.round(Math.max(1L,frames30)*1000.0/30.0);
    }
    Cue cueAt(long ms){
        int lo=0,hi=cues.size()-1;
        while(lo<=hi){
            int mid=(lo+hi)>>>1;
            Cue c=cues.get(mid);
            if(ms<c.start)hi=mid-1;
            else if(ms>=c.end)lo=mid+1;
            else return c;
        }
        return null;
    }
}



