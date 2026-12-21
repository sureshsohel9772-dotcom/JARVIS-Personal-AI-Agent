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
            assertTrue(b.fillEnd>b.start);assertTrue(b.labelAt>=b.fillEnd);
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
            for(int i=1;i<b.componentCount();i++)events.add(b.componentStart(i));
        }
        List<SoundEffectSynthesizer.SfxCue> cues=LocalFinalVideoService.nativePageSfxCues(p,scripts);
        assertTrue(cues.size()>=3);
        long last=-1000;
        for(SoundEffectSynthesizer.SfxCue cue:cues){
            assertEquals(.15f,cue.volumeRatio,.0001f);assertTrue(events.contains(cue.timestampMs));
            assertTrue(cue.timestampMs-last>=SoundEffectSynthesizer.MIN_SFX_SPACING_MS);last=cue.timestampMs;
        }
    }
}
