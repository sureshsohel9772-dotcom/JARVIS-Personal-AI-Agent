package com.jarvis.ai;

import java.util.*;

/** One shared, deterministic slot layout for all topics. No generated text is used as labels. */
final class Sample4ArtworkSlots {
    static final int MAX_SLOTS=8;
    static int columns(int n){return n<=5?n:4;}
    static int rows(int n){return (n+columns(n)-1)/columns(n);}
    /** Split unknown subjects at natural clauses, keeping every visible phrase contiguous
     * in the source, and cap the page density by joining adjacent clauses. */
    static List<String> adaptivePhrases(String script){
        List<String> phrases=new ArrayList<>();
        List<int[]> ranges=new ArrayList<>();
        java.util.regex.Matcher m=java.util.regex.Pattern.compile("[^,;।!?…—]+[,;।!?…—]*").matcher(script);
        while(m.find()){
            int a=m.start(),b=m.end();
            while(a<b&&Character.isWhitespace(script.charAt(a)))a++;
            while(b>a&&Character.isWhitespace(script.charAt(b-1)))b--;
            if(a<b)ranges.add(new int[]{a,b});
        }
        if(ranges.size()<=1)return Sample4PagePlan.groups(script);
        while(ranges.size()>4){
            int best=0;
            for(int i=1;i<ranges.size()-1;i++)
                if(ranges.get(i+1)[1]-ranges.get(i)[0]<ranges.get(best+1)[1]-ranges.get(best)[0])best=i;
            ranges.get(best)[1]=ranges.remove(best+1)[1];
        }
        for(int[] r:ranges)phrases.add(script.substring(r[0],r[1]));
        return phrases;
    }
    static Sample4MotionPlan.Page preview(String script){
        return Sample4MotionPlan.create(new LocalFinalEditPlan.Scene(1,0,12000,8000),script);
    }
    static boolean needsArtwork(Sample4MotionPlan.Page page){
        if(page.beats.isEmpty()||page.beats.size()>MAX_SLOTS)return false;
        // Prefer OCR-screened source illustrations for every visual beat, not just unknown topics.
        for(Sample4MotionPlan.Beat b:page.beats)if(b.illustrationEligible())return true;
        return false;
    }
    static String instruction(String script){
        Sample4MotionPlan.Page p=preview(script);
        int n=p.beats.size();
        if(Sample4PagePlan.textOnly(script))return "Very short introduction: use one minimal text-free line-art motif, centered on white. JARVIS draws the native title. ";
        if(n<1||n>MAX_SLOTS)return "Use separated text-free relevant line-art illustrations in the order of the scene script. No visible text. ";
        StringBuilder out=new StringBuilder("Make exactly ").append(n).append(" independent illustration cells in a ")
            .append(columns(n)).append("-column by ").append(rows(n)).append("-row equal grid, row-major, starting at top left. ")
            .append("Keep EACH object within the central 80% of its own cell in both directions. Leave every gutter fully pure white. Do not draw grid lines, arrows between cells, decorations, letters, digits, or captions. ")
            .append("Render detailed, recognizable professional editorial illustrations of the specific object or action for each exact phrase, not generic pictograms, emoji or stick figures. Use coherent perspective, visible mechanical details and soft cyan fills. Vary viewpoint and composition when a topic repeats. For a process, illustrate the action (e.g., a technician checking equipment), not merely the noun. Never print the phrases. Empty unused last-row cells stay white. ");
        for(int i=0;i<n;i++)out.append("Cell ").append(i+1).append(" meaning: ").append(p.beats.get(i).label).append("; ");
        return out.toString();
    }
    static final class Bounds {
        final int l,t,r,b;
        Bounds(int a,int c,int d,int e){l=a;t=c;r=d;b=e;}
        int width(){return r-l;}int height(){return b-t;}
    }
    static boolean ink(int pixel){
        int a=pixel>>>24,r=(pixel>>>16)&255,g=(pixel>>>8)&255,b=pixel&255;
        int min=Math.min(r,Math.min(g,b)),max=Math.max(r,Math.max(g,b));
        return a>40&&(min<224||max-min>23);
    }
    static boolean whiteEnough(int pixel){
        int a=pixel>>>24,r=(pixel>>>16)&255,g=(pixel>>>8)&255,b=pixel&255;
        return a<40||(Math.min(r,Math.min(g,b))>=235&&Math.max(r,Math.max(g,b))-Math.min(r,Math.min(g,b))<=17);
    }
    /** Reject merged/cropped/solid-background artwork, rather than assigning the wrong cell. */
    static List<Bounds> inspect(int[] pixels,int w,int h,int n){
        if(n<1||n>MAX_SLOTS||w<64||h<64||pixels.length!=(long)w*h)return Collections.emptyList();
        int cols=columns(n),rows=rows(n);
        List<Bounds> result=new ArrayList<>();
        for(int index=0;index<cols*rows;index++){
            int col=index%cols,row=index/cols,l=col*w/cols,r=(col+1)*w/cols,t=row*h/rows,b=(row+1)*h/rows;
            int padX=Math.max(2,(r-l)/14),padY=Math.max(2,(b-t)/14);
            int minX=r,minY=b,maxX=l-1,maxY=t-1,ink=0,edgeInk=0,edgeCount=0,dark=0;
            for(int y=t;y<b;y++)for(int x=l;x<r;x++){
                int pixel=pixels[y*w+x];
                boolean edge=x<l+padX||x>=r-padX||y<t+padY||y>=b-padY;
                if(edge){edgeCount++;if(!whiteEnough(pixel))edgeInk++;}
                if(!ink(pixel))continue;
                ink++;minX=Math.min(minX,x);maxX=Math.max(maxX,x);minY=Math.min(minY,y);maxY=Math.max(maxY,y);
                if(Math.min((pixel>>>16)&255,Math.min((pixel>>>8)&255,pixel&255))<150)dark++;
            }
            int area=(r-l)*(b-t);
            if(index>=n){if(ink>area/100)return Collections.emptyList();continue;}
            if(edgeInk>Math.max(2,edgeCount/100)||ink<Math.max(12,area/350)||ink>area*.58||dark<Math.max(8,area/2500)
                ||maxX-minX<(r-l)/12||maxY-minY<(b-t)/12)return Collections.emptyList();
            if(minX<l+padX/2||maxX>=r-padX/2||minY<t+padY/2||maxY>=b-padY/2)return Collections.emptyList();
            int margin=Math.max(2,Math.min(r-l,b-t)/50);
            result.add(new Bounds(Math.max(l,minX-margin),Math.max(t,minY-margin),Math.min(r,maxX+1+margin),Math.min(b,maxY+1+margin)));
        }
        return result;
    }
    private Sample4ArtworkSlots(){}
}
