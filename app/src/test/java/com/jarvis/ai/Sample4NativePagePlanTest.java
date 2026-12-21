package com.jarvis.ai;

import org.junit.Test;
import static org.junit.Assert.*;
import java.util.*;

public class Sample4NativePagePlanTest {
    @Test public void exactHindiAndNumbersArePreserved(){
        String script="अगर मैं तुम्हें बताऊँ कि सिर्फ 1 से 3 लाख रुपये लगाकर ऐसा बिजनेस शुरू कर सकते हो जिसमें हर महीने 50 हजार से 1 लाख तक की कमाई हो जाए… और वो भी पानी बेचकर?";
        List<String> groups=Sample4PagePlan.groups(script);
        assertEquals(script,String.join(" ",groups));
        assertTrue(groups.size()<=4);
        assertTrue(YouTubeWorkflowPlanner.buildChatGptImagePromptForScene("Test",2,script).contains("TEXT-FREE artwork"));
        assertTrue(YouTubeWorkflowPlanner.buildChatGptImagePromptForScene("Test",2,script).contains("exactly "+Sample4ArtworkSlots.preview(script).beats.size()+" independent illustration cells"));
    }
    @Test public void blankRevealHoldAndScrollIncludingLastScene(){
        String script="आज के वीडियो में मैं तुम्हें पूरा रास्ता बताने वाला हूँ — कितना लगता है, कितना कमाता है, कहाँ गलती होती है और कैसे 6-8 महीने में ब्रेक-ईवन आ जाता है।";
        LocalFinalEditPlan p=LocalFinalEditPlan.create(Collections.singletonList(script),Collections.singletonList(8000L),8000);
        LocalFinalEditPlan.Scene scene=p.scenes.get(0);
        List<Long> times=Sample4PagePlan.revealTimes(scene,Sample4PagePlan.groups(script));
        assertTrue(times.get(0)>scene.start);
        for(int i=1;i<times.size();i++)assertTrue(times.get(i)-times.get(i-1)>=320);
        assertTrue(times.get(times.size()-1)<Sample4PagePlan.scrollStart(scene));
        assertEquals(0f,Sample4PagePlan.scroll(scene,scene.start),0f);
        assertEquals(1f,Sample4PagePlan.scroll(scene,scene.end-35),0f);
        List<SoundEffectSynthesizer.SfxCue> cues=LocalFinalVideoService.nativePageSfxCues(p,Collections.singletonList(script));
        assertEquals(Sample4StyleProfile.SfxType.SWIPE,cues.get(cues.size()-1).type);
        for(SoundEffectSynthesizer.SfxCue cue:cues)assertEquals(.15f,cue.volumeRatio,.0001f);
    }
    @Test public void shortTitleIsNativeAndNoExtraWords(){
        assertTrue(Sample4PagePlan.textOnly("भाई सुनो…"));
        assertEquals(Collections.singletonList("भाई सुनो…"),Sample4PagePlan.groups("भाई सुनो…"));
        assertFalse(Sample4PagePlan.textOnly("हाँ! RO और वॉटर प्यूरीफायर बिजनेस।"));
    }
    @Test public void rejectedArtUsesOnlyScriptRelevantSketches(){
        assertEquals(Arrays.asList(Sample4RecoveryPlan.Icon.ROADMAP,Sample4RecoveryPlan.Icon.INVESTMENT,
            Sample4RecoveryPlan.Icon.EARNINGS,Sample4RecoveryPlan.Icon.WARNING,Sample4RecoveryPlan.Icon.CALENDAR),
            Sample4RecoveryPlan.icons("पूरा रास्ता, कितना लगता है, कितना कमाता है, कहाँ गलती होती है, 6-8 महीने में ब्रेक-ईवन"));
        assertTrue(Sample4RecoveryPlan.icons("आज सुनिए।").isEmpty());
        assertTrue(Sample4RecoveryPlan.rejectsArtwork("गलत हिंदी","",true));
        assertTrue(Sample4RecoveryPlan.rejectsArtwork("","123",true));
        assertTrue(Sample4RecoveryPlan.rejectsArtwork("","",false));
        assertFalse(Sample4RecoveryPlan.rejectsArtwork("","",true));
    }
}
