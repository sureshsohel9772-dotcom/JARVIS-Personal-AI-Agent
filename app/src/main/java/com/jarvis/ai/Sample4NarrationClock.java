package com.jarvis.ai;

import java.util.*;

/** Timing aid, not speech recognition. A compact 20ms RMS envelope detects quiet intervals
 * without retaining the narration or changing its samples. Fall back to script timing safely. */
final class Sample4NarrationClock {
    static final int WINDOW_MS=20;
    private final float[] levels;
    private final float threshold;
    private final int first,last;
    private final int[] activePrefix;
    private final List<long[]> pauses=new ArrayList<>();
    Sample4NarrationClock(float[] rms){
        levels=Arrays.copyOf(rms,rms.length);
        float peak=0;for(float v:levels)if(Float.isFinite(v))peak=Math.max(peak,v);
        threshold=Math.max(.003f,peak*.075f);
        int a=0,b=levels.length-1;
        while(a<levels.length&&quiet(a))a++;
        while(b>=a&&quiet(b))b--;
        first=a;last=b;
        activePrefix=new int[levels.length+1];
        for(int i=0;i<levels.length;i++)activePrefix[i+1]=activePrefix[i]+(quiet(i)?0:1);
        for(int i=a;i<=b;){
            if(!quiet(i)){i++;continue;}
            int j=i+1;while(j<=b&&quiet(j))j++;
            if(j-i>=6)pauses.add(new long[]{i*(long)WINDOW_MS,j*(long)WINDOW_MS});
            i=j;
        }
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
    private int frame(long ms){return (int)Math.max(0,Math.min(levels.length,ms/WINDOW_MS));}
    private int activeAt(long ms){return activePrefix[frame(ms)];}

    long speechStart(long start,long end){
        if(!usable())return start;
        for(int i=frame(start);i<frame(end);i++)if(!quiet(i))return clamp(i*(long)WINDOW_MS,start,end);
        return start;
    }
    long speechEnd(long start,long end){
        if(!usable())return end;
        for(int i=Math.min(levels.length-1,frame(end)-1);i>=frame(start);i--)
            if(!quiet(i))return clamp((i+1L)*WINDOW_MS,start,end);
        return start;
    }
    /** Convert a fraction of active speech to its actual timeline position.
     * Quiet gaps consume wall time, not spoken-script weight. */
    long phraseTime(long start,long end,double fraction){
        fraction=Math.max(0,Math.min(1,fraction));
        long linear=start+Math.round((end-start)*fraction);
        if(!usable()||end<=start)return linear;
        int a=frame(start),b=frame(end),count=activePrefix[b]-activePrefix[a];
        if(count<5)return linear;
        int target=activePrefix[a]+Math.min(count-1,(int)Math.floor(count*fraction));
        int lo=a,hi=b-1;
        while(lo<hi){int m=(lo+hi)/2;if(activePrefix[m+1]<=target)lo=m+1;else hi=m;}
        return clamp(lo*(long)WINDOW_MS,start,end);
    }
    /** Match all scene seams together, rather than snapping independent wall-clock
     * guesses. Prefer real pauses and consistent active-speech/weight ratios.
     * Each seam is late in the pause so its previous page has room to exit. */
    long[] alignedBoundaries(double[] weights,long duration){
        int n=weights.length;long[] fallback=new long[n+1];fallback[n]=duration;
        double sum=0;for(double w:weights)sum+=w;
        double used=0;for(int i=1;i<n;i++){used+=weights[i-1];fallback[i]=Math.round(duration*used/sum);}
        if(n<2||!usable())return fallback;
        int total=activeAt(duration);
        if(total<n*5)return fallback;
        long minSpan=Math.min(250,Math.max(60,duration/(n*5L)));
        List<long[]> candidates=new ArrayList<>();candidates.add(new long[]{0});
        used=0;
        for(int i=1;i<n;i++){
            used+=weights[i-1];
            double expected=total*used/sum;
            long target=phraseTime(0,duration,used/sum);
            long lower=i*minSpan,upper=duration-(n-i)*minSpan;
            TreeSet<Long> times=new TreeSet<>();
            times.add(clamp(target,lower,upper));
            times.add(clamp(fallback[i],lower,upper));
            // Bounded candidate set: nearby pauses, in active speech rather than wall time.
            final double e=expected;
            List<long[]> nearby=new ArrayList<>();
            double radius=Math.max(35,Math.min(220,total/(double)n*.95));
            for(long[] pause:pauses){
                long cut=pause[1]-Math.min(60,(pause[1]-pause[0])/5);
                if(cut>=lower&&cut<=upper&&Math.abs(activeAt(cut)-e)<=radius)nearby.add(pause);
            }
            nearby.sort(Comparator.comparingDouble(q->Math.abs(activeAt(q[0])-e)-Math.min(20,(q[1]-q[0])/40.0)));
            for(int k=0;k<Math.min(28,nearby.size());k++){
                long[] q=nearby.get(k);times.add(q[1]-Math.min(60,(q[1]-q[0])/5));
            }
            long[] row=new long[times.size()];int k=0;for(long t:times)row[k++]=t;
            candidates.add(row);
        }
        candidates.add(new long[]{duration});
        double[][] cost=new double[n+1][];int[][] prev=new int[n+1][];
        cost[0]=new double[]{0};prev[0]=new int[]{-1};used=0;
        for(int i=1;i<=n;i++){
            used+=weights[i-1];
            long[] row=candidates.get(i),prior=candidates.get(i-1);
            cost[i]=new double[row.length];Arrays.fill(cost[i],Double.POSITIVE_INFINITY);
            prev[i]=new int[row.length];Arrays.fill(prev[i],-1);
            double expectedScene=total*weights[i-1]/sum,expectedPrefix=total*used/sum;
            for(int j=0;j<row.length;j++){
                long t=row[j];int active=activeAt(t);
                double deviation=(active-expectedPrefix)/Math.max(15,total/(double)n);
                long quietTail=t-speechEnd(Math.max(0,t-1000),t);
                // A genuine trailing pause earns a modest bonus; never trade a whole phrase for it.
                long lead=0;
                for(int f=frame(t);f<levels.length&&quiet(f)&&lead<1000;f++)lead+=WINDOW_MS;
                double seam=i==n?0:deviation*deviation*.55
                    +(quietTail>=100?-.23*Math.min(1,quietTail/320.0):.14)
                    +Math.min(.55,Math.max(0,lead-80)/700.0);
                for(int k=0;k<prior.length;k++){
                    if(t-prior[k]<minSpan)continue;
                    int spoken=active-activeAt(prior[k]);
                    if(spoken<Math.min(5,expectedScene*.2))continue;
                    double rate=(spoken-expectedScene)/Math.max(10,expectedScene);
                    double score=cost[i-1][k]+rate*rate+seam;
                    if(score<cost[i][j]){cost[i][j]=score;prev[i][j]=k;}
                }
            }
        }
        if(prev[n][0]<0)return fallback;
        long[] result=new long[n+1];int at=0;
        for(int i=n;i>=0;i--){result[i]=candidates.get(i)[at];at=prev[i][at];}
        return result;
    }

    /** Number of detected genuine quiet intervals (>=120ms) across the analysed audio. */
    int pauseCount(){return pauses.size();}

    /** Duration of active (non-quiet) speech within [startMs, endMs] measured in 20ms RMS windows. */
    long activeSpeechMs(long startMs,long endMs){
        if(!usable()||endMs<=startMs)return 0L;
        int a=frame(startMs),b=frame(endMs);
        return Math.max(0,activePrefix[b]-activePrefix[a])*(long)WINDOW_MS;
    }

    /** Duration of quiet/pause intervals within [startMs, endMs]. */
    long totalSilenceMs(long startMs,long endMs){
        if(endMs<=startMs)return 0L;
        return Math.max(0L,(endMs-startMs)-activeSpeechMs(startMs,endMs));
    }

    /** Fraction of [startMs, endMs] containing active speech energy (0..1). */
    double speechRatio(long startMs,long endMs){
        if(endMs<=startMs)return 0.0;
        return Math.max(0.0,Math.min(1.0,activeSpeechMs(startMs,endMs)/(double)(endMs-startMs)));
    }

    /**
     * Honest confidence label for energy-envelope alignment.
     * Acoustic RMS never claims HIGH exact word-level speech recognition.
     */
    String confidenceForRange(long startMs,long endMs){
        if(!usable()||endMs<=startMs)return Sample4WordSyncPlan.CONFIDENCE_LOW;
        double ratio=speechRatio(startMs,endMs);
        return (ratio>=0.15&&ratio<=0.99)?Sample4WordSyncPlan.CONFIDENCE_MEDIUM:Sample4WordSyncPlan.CONFIDENCE_LOW;
    }

    /**
     * Builds a composite narration clock for non-contiguous preview segments by concatenating
     * the exact 20ms RMS windows from the full voice-over without re-estimating pauses.
     */
    Sample4NarrationClock slice(List<long[]> segmentsMs){
        if(!usable()||segmentsMs==null||segmentsMs.isEmpty())return null;
        int totalFrames=0;
        for(long[] seg:segmentsMs){
            if(seg==null||seg.length<2||seg[1]<=seg[0])continue;
            totalFrames+=Math.max(1,(int)((seg[1]-seg[0]+WINDOW_MS-1)/WINDOW_MS));
        }
        if(totalFrames<5)return null;
        float[] combined=new float[totalFrames];
        int dst=0;
        for(long[] seg:segmentsMs){
            if(seg==null||seg.length<2||seg[1]<=seg[0])continue;
            int count=Math.max(1,(int)((seg[1]-seg[0]+WINDOW_MS-1)/WINDOW_MS));
            int srcStart=frame(seg[0]);
            for(int k=0;k<count&&dst<combined.length;k++){
                int src=srcStart+k;
                combined[dst++]=(src>=0&&src<levels.length)?levels[src]:0f;
            }
        }
        Sample4NarrationClock sliced=new Sample4NarrationClock(combined);
        return sliced.usable()?sliced:null;
    }
}
