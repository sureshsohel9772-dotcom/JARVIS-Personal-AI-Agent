package com.jarvis.ai;

import java.util.Arrays;

/** Timing aid, not speech recognition. A compact 20ms RMS envelope detects quiet intervals
 * without retaining the narration or changing its samples. Fall back to script timing safely. */
final class Sample4NarrationClock {
    static final int WINDOW_MS=20;
    private final float[] levels;
    private final float threshold;
    private final int first,last;
    Sample4NarrationClock(float[] rms){
        levels=Arrays.copyOf(rms,rms.length);
        float peak=0;for(float v:levels)if(Float.isFinite(v))peak=Math.max(peak,v);
        threshold=Math.max(.003f,peak*.075f);
        int a=0,b=levels.length-1;
        while(a<levels.length&&quiet(a))a++;
        while(b>=a&&quiet(b))b--;
        first=a;last=b;
    }
    boolean usable(){return last>=first&&last-first>=4;}
    private boolean quiet(int i){return !Float.isFinite(levels[i])||levels[i]<threshold;}
    private long clamp(long t,long lo,long hi){return Math.max(lo,Math.min(hi,t));}
    /** Pick the midpoint of a real >=80ms quiet run near the estimated scene cut. */
    long sceneBoundary(long target,long lo,long hi){
        if(!usable()||lo>hi)return target;
        long result=clamp(target,lo,hi),distance=501;
        int begin=Math.max(0,(int)((target-500)/WINDOW_MS)-4),end=Math.min(levels.length-1,(int)((target+500)/WINDOW_MS)+4);
        for(int i=begin;i<=end;){
            if(!quiet(i)){i++;continue;}
            int j=i+1;while(j<=end&&quiet(j))j++;
            if(j-i>=4){
                long midpoint=(i+j)*WINDOW_MS/2L,d=Math.abs(midpoint-target);
                if(midpoint>=lo&&midpoint<=hi&&d<distance){result=midpoint;distance=d;}
            }
            i=j;
        }
        return result;
    }
    /** Near an estimated phrase onset, use the end of a genuine short pause if present.
     * Limit the snap to 240ms; no word recognition or invented word timestamps. */
    long phraseOnset(long start,long end,double fraction){
        long target=phraseTime(start,end,fraction);
        if(!usable()||end<=start)return target;
        int from=Math.max(1,(int)((target-390)/WINDOW_MS));
        int to=Math.min(levels.length-1,(int)((target+240)/WINDOW_MS));
        long best=target,dist=241;
        for(int j=from;j<=to;j++){
            if(quiet(j)||!quiet(j-1))continue;
            int i=j-1;
            while(i>=0&&quiet(i)&&j-i<=24)i--;
            if(j-i-1<4)continue;
            long onset=j*(long)WINDOW_MS,d=Math.abs(onset-target);
            if(onset>=start&&onset<end&&d<dist){best=onset;dist=d;}
        }
        return best;
    }
    /** Retain phrase order; distribute estimated words over active speech rather than long pauses. */
    long phraseTime(long start,long end,double fraction){
        fraction=Math.max(0,Math.min(1,fraction));
        long linear=start+Math.round((end-start)*fraction);
        if(!usable()||end<=start)return linear;
        int a=Math.max(first,(int)(start/WINDOW_MS)),b=Math.min(last,(int)((end-1)/WINDOW_MS));
        if(a>b)return linear;
        int count=0;for(int i=a;i<=b;i++)if(!quiet(i))count++;
        if(count<5)return linear;
        int target=(int)Math.round((count-1)*fraction),seen=0;
        long active=linear;
        for(int i=a;i<=b;i++)if(!quiet(i)&&seen++==target){active=(long)i*WINDOW_MS;break;}
        // Limit corrections: quiet syllables may be mistaken for pauses, so don't pretend to align words exactly.
        return clamp(linear+Math.round(Math.max(-650,Math.min(650,active-linear))*.75),start,end);
    }
}
