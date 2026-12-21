package com.jarvis.ai;

import org.junit.Test;
import static org.junit.Assert.*;
import java.util.*;

public class LongVideoExportPlanTest {
    private LocalFinalEditPlan plan(long duration,int scenes,boolean pauses){
        List<String> scripts=new ArrayList<>();
        String[] topics={"कैमरों की सफाई करें।","ग्राहक को सही जानकारी दें।","सौर पैनल लगाएँ।","पानी की मशीन और फिल्टर की जांच करें।"};
        for(int i=0;i<scenes;i++)scripts.add(topics[i%topics.length]);
        Sample4NarrationClock clock=null;
        if(pauses){
            float[] rms=new float[(int)(duration/20)+1];
            Arrays.fill(rms,.12f);
            for(int i=210;i<rms.length;i+=250)Arrays.fill(rms,i,Math.min(i+14,rms.length),0f);
            clock=new Sample4NarrationClock(rms);
        }
        return LocalFinalEditPlan.createNative(scripts,duration,clock);
    }
    @Test public void tenThroughThirtyMinutesNeverDropOrDuplicateFrames(){
        for(int minutes:new int[]{10,15,20,30})for(boolean pauses:new boolean[]{false,true}){
            long duration=minutes*60_000L;
            LocalFinalEditPlan p=plan(duration,minutes*12,pauses);
            List<LongVideoExportPlan.Part> parts=LongVideoExportPlan.parts(p);
            assertEquals((int)Math.ceil(duration/150_000.0),parts.size());
            long end=0,frames=0;
            for(int i=0;i<parts.size();i++){
                LongVideoExportPlan.Part part=parts.get(i);
                assertEquals(i+1,part.number);
                assertEquals(end,part.start);
                assertEquals(0L,part.start%100);
                assertTrue(part.duration()>0&&part.duration()<=180_000);
                if(i<parts.size()-1)assertEquals(0L,part.end%100);
                frames+=part.frames();end=part.end;
            }
            assertEquals(duration,end);
            assertEquals((duration*30+999)/1000,frames);
            assertEquals(duration,p.scenes.get(p.scenes.size()-1).end);
            assertEquals(8_000_000,LongVideoExportPlan.VIDEO_BITRATE);
        }
    }
    @Test public void shortAcceptedVideoKeepsOriginalDirectRoute(){
        LocalFinalEditPlan p=plan(102_237L,20,true);
        assertFalse(LongVideoExportPlan.segmented(p.duration));
        assertEquals(1,LongVideoExportPlan.parts(p).size());
        assertEquals(p.duration,LongVideoExportPlan.parts(p).get(0).duration());
    }
    @Test public void fractionalFinalFrameNeverChangesGlobalAudioLength(){
        LocalFinalEditPlan p=plan(907_217L,180,false);
        List<LongVideoExportPlan.Part> parts=LongVideoExportPlan.parts(p);
        assertEquals(p.duration,parts.get(parts.size()-1).end);
        assertEquals((p.duration*30+999)/1000,parts.stream().mapToLong(LongVideoExportPlan.Part::frames).sum());
    }
    @Test public void onlyFinalExportsMayExceedOldArtifactLimit(){
        assertEquals(256L*1024*1024,LongVideoExportPlan.artifactLimit("images"));
        assertEquals(256L*1024*1024,LongVideoExportPlan.artifactLimit("clips"));
        assertEquals(3L*1024*1024*1024,LongVideoExportPlan.artifactLimit("final"));
        assertTrue(LongVideoExportPlan.estimatedMp4Bytes(30*60_000L)<LongVideoExportPlan.artifactLimit("final"));
    }
}
