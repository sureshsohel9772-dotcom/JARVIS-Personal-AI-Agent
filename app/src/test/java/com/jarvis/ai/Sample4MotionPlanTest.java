package com.jarvis.ai;
import java.util.*;
import java.util.stream.Collectors;
import org.junit.Test;
import static org.junit.Assert.*;
public class Sample4MotionPlanTest {
    @Test public void sample4ExactLabelsAndOrder(){
        String script="अगर मैं तुम्हें बताऊँ कि सिर्फ 1 से 3 लाख रुपये लगाकर ऐसा बिजनेस शुरू कर सकते हो जिसमें हर महीने 50 हजार से 1 लाख तक की कमाई हो जाए… और वो भी पानी बेचकर?";
        LocalFinalEditPlan.Scene scene=new LocalFinalEditPlan.Scene(1,0,12500,8000);
        Sample4MotionPlan.Page page=Sample4MotionPlan.create(scene,script);
        assertEquals("अगर मैं तुम्हें बताऊँ",page.heading);
        assertEquals(Arrays.asList("सिर्फ 1 से 3 लाख रुपये","हर महीने 50 हजार से 1 लाख तक","और वो भी पानी बेचकर?"),page.beats.stream().map(b->b.label).collect(Collectors.toList()));
        assertEquals(Arrays.asList(Sample4RecoveryPlan.Icon.INVESTMENT,Sample4RecoveryPlan.Icon.EARNINGS,Sample4RecoveryPlan.Icon.WATER),page.beats.stream().map(b->b.icon).collect(Collectors.toList()));
        long last=-1;
        for(Sample4MotionPlan.Beat b:page.beats){
            assertTrue(script.contains(b.label));assertTrue(b.start>last);
            assertTrue(b.fillEnd>b.start);assertTrue(b.labelAt>=b.start&&b.labelAt<=b.fillEnd);
            assertTrue(b.fillEnd<Sample4PagePlan.scrollStart(scene));last=b.start;
        }
    }
    @Test public void nativeRibbonUsesExactQualifierAndMainLabel(){
        List<String> labels=Arrays.asList("सिर्फ 1 से 3 लाख रुपये","हर महीने 50 हजार से 1 लाख तक","और वो भी पानी बेचकर?");
        List<String> prefixes=Arrays.asList("सिर्फ","हर महीने","और वो भी");
        for(int i=0;i<labels.size();i++){
            Sample4MotionPlan.Beat beat=new Sample4MotionPlan.Beat(
                new Sample4RecoveryPlan.Icon[]{Sample4RecoveryPlan.Icon.INVESTMENT,Sample4RecoveryPlan.Icon.EARNINGS,Sample4RecoveryPlan.Icon.WATER}[i],
                labels.get(i),0,10,1400,1400);
            assertEquals(prefixes.get(i),beat.prefix());
            assertEquals(beat.label,beat.prefix()+" "+beat.mainLabel());
            assertTrue(beat.highlighted());
            assertEquals(i==1?2:3,beat.componentCount());
            assertTrue(beat.componentStart(1)>beat.start);
            assertTrue(beat.componentStart(beat.componentCount()-1)<beat.fillEnd);
        }
    }
    @Test public void groupedSketchComponentsTraceAndFillSequentially(){
        assertEquals(0f,Sample4PagePlan.partProgress(0f,0,3),0f);
        assertEquals(.75f,Sample4PagePlan.partProgress(.25f,0,3),.0001f);
        assertEquals(0f,Sample4PagePlan.partProgress(.25f,1,3),0f);
        assertEquals(1f,Sample4PagePlan.partProgress(.5f,0,3),0f);
        assertEquals(.5f,Sample4PagePlan.partProgress(.5f,1,3),.0001f);
        assertEquals(0f,Sample4PagePlan.partProgress(.5f,2,3),0f);
        for(int i=0;i<3;i++)assertEquals(1f,Sample4PagePlan.partProgress(1f,i,3),0f);
    }
    @Test public void previousSketchOutputsRemainRecognized(){
        assertTrue(Sample4PagePlan.isSketchMode("SAMPLE4_NATIVE_SKETCH_V4"));
        assertTrue(Sample4PagePlan.isNativeMode("SAMPLE4_NATIVE_SKETCH_V4"));
        assertTrue(Sample4PagePlan.isSketchMode("SAMPLE4_NATIVE_SKETCH_V5"));
        assertTrue(Sample4PagePlan.isSketchMode(Sample4PagePlan.MODE));
        assertFalse(Sample4PagePlan.isSketchMode("SAMPLE4_NATIVE_ARTWORK_V3"));
    }
    @Test public void roadmapBeatsAreSeparateAndBreakEvenIsOneLabel(){
        String script="आज के वीडियो में मैं तुम्हें पूरा रास्ता बताने वाला हूँ — कितना लगता है, कितना कमाता है, कहाँ गलती होती है और कैसे 6-8 महीने में ब्रेक-ईवन आ जाता है।";
        Sample4MotionPlan.Page page=Sample4MotionPlan.create(new LocalFinalEditPlan.Scene(1,0,12000,8000),script);
        assertEquals("आज के वीडियो में",page.heading);
        assertEquals(Arrays.asList("पूरा रास्ता","कितना लगता है","कितना कमाता है","कहाँ गलती होती है","6-8 महीने में ब्रेक-ईवन"),page.beats.stream().map(b->b.label).collect(Collectors.toList()));
    }
    @Test public void noUnrelatedIconsForUnknownTopicsAndShortTitle(){
        Sample4MotionPlan.Page p=Sample4MotionPlan.create(new LocalFinalEditPlan.Scene(1,0,900,4000),"भाई सुनो…");
        assertEquals(1,p.beats.size());assertNull(p.beats.get(0).icon);
        assertEquals("भाई सुनो…",p.beats.get(0).label);
        assertTrue(p.beats.get(0).start>0);
        p=Sample4MotionPlan.create(new LocalFinalEditPlan.Scene(1,0,6000,8000),"एक नई कहानी सुनिए।");
        assertNull(p.beats.get(0).icon);assertEquals("एक नई कहानी सुनिए।",p.beats.get(0).label);
    }
    @Test public void effectsUseSameBeatClockAndExactGain(){
        List<String> scripts=Collections.singletonList("सिर्फ 1 से 3 लाख रुपये लगाकर हर महीने 50 हजार से 1 लाख तक की कमाई");
        LocalFinalEditPlan p=LocalFinalEditPlan.create(scripts,Collections.singletonList(8000L),8000L);
        Sample4MotionPlan.Page page=Sample4MotionPlan.create(p.scenes.get(0),scripts.get(0));
        Set<Long> events=new HashSet<>();events.add(Sample4PagePlan.scrollStart(p.scenes.get(0)));
        for(Sample4MotionPlan.Beat b:page.beats){
            events.add(b.start);events.add(b.labelAt);
            for(int i=0;i<b.componentCount();i++)events.add(b.componentFillStart(i));
        }
        List<SoundEffectSynthesizer.SfxCue> cues=LocalFinalVideoService.nativePageSfxCues(p,scripts);
        assertTrue(cues.size()>=3);
        long last=-1000;
        Sample4StyleProfile.SfxType previous=null;
        for(SoundEffectSynthesizer.SfxCue cue:cues){
            assertEquals(.15f,cue.volumeRatio,.0001f);assertTrue(events.contains(cue.timestampMs));
            assertTrue(cue.timestampMs-last>=Math.max(SoundEffectSynthesizer.MIN_SFX_SPACING_MS,previous==Sample4StyleProfile.SfxType.SWIPE?340:0));
            last=cue.timestampMs;previous=cue.type;
        }
    }

    @Test public void silenceMovesSceneCutButRetainsFullAudioAndScript(){
        float[] rms=new float[500];Arrays.fill(rms,.2f);
        // 400ms natural break near the proportional boundary at five seconds.
        Arrays.fill(rms,250,270,0);
        Sample4NarrationClock clock=new Sample4NarrationClock(rms);
        assertTrue(clock.usable());
        assertEquals(5200,clock.sceneBoundary(5000,4500,5500));
        List<String> scripts=Arrays.asList("पहला कदम", "दूसरा चरण");
        // Repeated identical script lengths create an unambiguous proportional boundary.
        scripts=Arrays.asList("पहला कदम","पहला कदम");
        LocalFinalEditPlan plan=LocalFinalEditPlan.create(scripts,Arrays.asList(4000L,4000L),10000,clock);
        assertTrue(plan.pauseAssisted);assertEquals(0,plan.scenes.get(0).start);
        assertEquals(5200,plan.scenes.get(0).end);assertEquals(5200,plan.scenes.get(1).start);
        assertEquals(10000,plan.scenes.get(1).end);
        assertEquals(String.join(" ",scripts),plan.cues.stream().map(c->c.text).collect(Collectors.joining(" ")));
    }
    @Test public void phraseClockSkipsLongSilencesWithBoundedCorrection(){
        float[] rms=new float[500];Arrays.fill(rms,.2f);
        Arrays.fill(rms,0,50,0);
        Sample4NarrationClock clock=new Sample4NarrationClock(rms);
        long onset=clock.phraseTime(0,10000,0);
        assertTrue(onset>0&&onset<=650);
        long previous=-1;
        for(int i=0;i<=20;i++){
            long t=clock.phraseTime(0,10000,i/20.0);
            assertTrue(t>=previous&&t>=0&&t<=10000);previous=t;
        }
        Sample4NarrationClock silent=new Sample4NarrationClock(new float[500]);
        assertFalse(silent.usable());assertEquals(2500,silent.phraseTime(0,10000,.25));
    }
    @Test public void shortSceneAndDenseBeatsStayBeforeScroll(){
        String script="कैमरों की सफाई, वीडियो क्वालिटी चेक, वायरिंग की जांच, हार्ड डिस्क हेल्थ और रिकॉर्डिंग सेटिंग्स";
        for(long span:new long[]{600,900,4000,8000,12000}){
            LocalFinalEditPlan.Scene scene=new LocalFinalEditPlan.Scene(1,0,span,4000);
            Sample4MotionPlan.Page page=Sample4MotionPlan.create(scene,script);
            long last=0;
            for(Sample4MotionPlan.Beat b:page.beats){
                assertTrue(b.start>=last);assertTrue(b.fillEnd>=b.start);
                assertTrue(b.labelAt>=b.start&&b.labelAt<=b.fillEnd);
                assertTrue(b.fillEnd<Sample4PagePlan.scrollStart(scene));
                for(int i=0;i<b.componentCount();i++)assertTrue(b.componentFillStart(i)>=b.componentStart(i));
                last=b.start;
            }
        }
    }
}
