package com.jarvis.ai;

import java.util.*;

/** Frame-aligned render ranges on ONE original narration clock. No scene,
 * speech, reveal, SFX or scroll timestamp is regenerated for individual parts. */
final class LongVideoExportPlan {
    static final long MAX_DURATION_MS = 30L * 60 * 1000;
    static final long SEGMENT_THRESHOLD_MS = 180_000;
    static final long TARGET_PART_MS = 150_000;
    static final long FRAME_GRID_MS = 100; // exactly three frames at 30 fps
    static final int VIDEO_BITRATE = 8_000_000;
    static final long FINAL_ARTIFACT_BYTES = 3L * 1024 * 1024 * 1024;
    static final long OTHER_ARTIFACT_BYTES = 256L * 1024 * 1024;
    static final class Part {
        final int number;
        final long start,end;
        Part(int number,long start,long end){this.number=number;this.start=start;this.end=end;}
        long duration(){return end-start;}
        long frames(){return (duration()*30+999)/1000;}
    }
    static boolean segmented(long duration){return duration>SEGMENT_THRESHOLD_MS;}
    static long artifactLimit(String subdirectory) {
        return "final".equals(subdirectory)?FINAL_ARTIFACT_BYTES:OTHER_ARTIFACT_BYTES;
    }
    static List<Part> parts(LocalFinalEditPlan plan){
        long total=plan.duration;
        if(total<=0||total>MAX_DURATION_MS)throw new IllegalArgumentException("Invalid long-video narration length");
        if(!segmented(total))return Collections.singletonList(new Part(1,0,total));
        int count=(int)((total+TARGET_PART_MS-1)/TARGET_PART_MS);
        List<Part> result=new ArrayList<>(count);
        long start=0;
        for(int i=1;i<=count;i++){
            long ideal=Math.round((total*i/(double)count)/FRAME_GRID_MS)*FRAME_GRID_MS;
            long end=total;
            if(i<count){
                // Prefer a nearby existing scene seam. Keep the cut on the original
                // 30fps grid so adjacent segments never add or drop a fractional frame.
                end=ideal;long best=8_001;
                for(LocalFinalEditPlan.Scene scene:plan.scenes){
                    if(scene.end>=total)break;
                    long cut=Math.round(scene.end/(double)FRAME_GRID_MS)*FRAME_GRID_MS;
                    long delta=Math.abs(cut-ideal);
                    if(delta<best&&cut>start+30_000&&cut<total-30_000){
                        best=delta;end=cut;
                    }
                }
            }
            if(end<=start||end-start>SEGMENT_THRESHOLD_MS)throw new IllegalArgumentException("Invalid render part");
            result.add(new Part(i,start,end));start=end;
        }
        return Collections.unmodifiableList(result);
    }
    /** Rough disk planning at the requested quality, accounting for AAC and
     * container overhead; this is not a promise of the encoder's actual size. */
    static long estimatedMp4Bytes(long ms){return (ms*(VIDEO_BITRATE+256_000L)+7999)/8000+8L*1024*1024;}
    /** Returns measured render throughput in frames/sec (0 if unavailable). */
    static double renderSpeedFps(long completedDurationMs, long elapsedMs) {
        if (completedDurationMs <= 0L || elapsedMs <= 0L) return 0.0;
        double renderedFrames = (completedDurationMs * 30.0) / 1000.0;
        return Math.round((renderedFrames * 1000.0 / elapsedMs) * 10.0) / 10.0;
    }
    /** Returns estimated remaining seconds for long-video export (-1 if insufficient data). */
    static long estimateRemainingSec(long completedDurationMs, long totalDurationMs, long elapsedMs) {
        if (completedDurationMs <= 0L || totalDurationMs <= completedDurationMs || elapsedMs <= 0L) return -1L;
        double msPerMediaMs = elapsedMs / (double) completedDurationMs;
        long remainingMediaMs = totalDurationMs - completedDurationMs;
        return Math.max(0L, Math.round((remainingMediaMs * msPerMediaMs) / 1000.0));
    }
    private LongVideoExportPlan(){}
}
