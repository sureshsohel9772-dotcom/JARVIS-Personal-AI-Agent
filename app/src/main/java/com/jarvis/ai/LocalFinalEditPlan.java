package com.jarvis.ai;

import java.util.*;
/** Estimates scene/caption timing from the exact script and measured narration length. */
final class LocalFinalEditPlan {
    static final class Scene {
        final long start,end,source; final int number;
        Scene(int n,long s,long e,long d){number=n;start=s;end=e;source=d;}
        float speed(){return source/(float)(end-start);}
    }
    static final class Cue {
        final long start,end;final String text;
        Cue(long s,long e,String t){start=s;end=e;text=t;}
    }
    final long duration;
    boolean showCaptions=true;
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
        if(scripts.isEmpty()||scripts.size()!=lengths.size()||duration<scripts.size()*250L)
            throw new IllegalArgumentException("Invalid narration timeline");
        LocalFinalEditPlan p=new LocalFinalEditPlan(duration);long total=0,used=0,start=0;
        for(String s:scripts){if(normalize(s).isEmpty())throw new IllegalArgumentException("Missing scene script");total+=weight(s);}
        for(int i=0;i<scripts.size();i++){
            String s=scripts.get(i);used+=weight(s);
            long end=i==scripts.size()-1?duration:Math.round(duration*used/(double)total);
            if(end<=start||lengths.get(i)<=0)throw new IllegalArgumentException("Empty scene duration");
            Scene scene=new Scene(i+1,start,end,lengths.get(i));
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
    Cue cueAt(long ms){for(Cue c:cues)if(ms>=c.start&&ms<c.end)return c;return null;}
}
