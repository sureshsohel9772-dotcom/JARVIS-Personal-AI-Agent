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
        assertEquals(Arrays.asList("सिर्फ 1 से 3 लाख रुपये","हर महीने 50 हजार से 1 लाख तक","पानी बेचकर?"),page.beats.stream().map(b->b.label).collect(Collectors.toList()));
        assertEquals(Arrays.asList(Sample4RecoveryPlan.Icon.INVESTMENT,Sample4RecoveryPlan.Icon.EARNINGS,Sample4RecoveryPlan.Icon.WATER),page.beats.stream().map(b->b.icon).collect(Collectors.toList()));
        long last=-1;
        for(Sample4MotionPlan.Beat b:page.beats){
            assertTrue(script.contains(b.label));assertTrue(b.start>last);
            assertTrue(b.fillEnd>b.start);assertTrue(b.labelAt>=b.fillEnd);
            assertTrue(b.fillEnd<Sample4PagePlan.scrollStart(scene));last=b.start;
        }
    }
    @Test public void roadmapBeatsAreSeparateAndBreakEvenIsOneLabel(){
        String script="आज के वीडियो में मैं तुम्हें पूरा रास्ता बताने वाला हूँ — कितना लगता है, कितना कमाता है, कहाँ गलती होती है और कैसे 6-8 महीने में ब्रेक-ईवन आ जाता है।";
        Sample4MotionPlan.Page page=Sample4MotionPlan.create(new LocalFinalEditPlan.Scene(1,0,12000,8000),script);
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
        for(Sample4MotionPlan.Beat b:page.beats){events.add(b.start);events.add(b.labelAt);}
        List<SoundEffectSynthesizer.SfxCue> cues=LocalFinalVideoService.nativePageSfxCues(p,scripts);
        assertTrue(cues.size()>=3);
        long last=-1000;
        for(SoundEffectSynthesizer.SfxCue cue:cues){
            assertEquals(.15f,cue.volumeRatio,.0001f);assertTrue(events.contains(cue.timestampMs));
            assertTrue(cue.timestampMs-last>=SoundEffectSynthesizer.MIN_SFX_SPACING_MS);last=cue.timestampMs;
        }
    }
}
