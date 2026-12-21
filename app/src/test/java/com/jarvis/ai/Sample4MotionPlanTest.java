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
        assertTrue(Sample4PagePlan.isSketchMode("SAMPLE4_NATIVE_SKETCH_V6"));
        assertTrue(Sample4PagePlan.isSketchMode("SAMPLE4_NATIVE_SKETCH_V7"));
        assertTrue(Sample4PagePlan.isSketchMode(Sample4PagePlan.MODE));
        assertTrue(Sample4PagePlan.isSketchMode("SAMPLE4_NATIVE_SKETCH_V13"));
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
    @Test public void phraseClockUsesActualActiveSpeechAndSkipsLongSilences(){
        float[] rms=new float[500];Arrays.fill(rms,.2f);
        Arrays.fill(rms,0,50,0);
        Sample4NarrationClock clock=new Sample4NarrationClock(rms);
        long onset=clock.phraseTime(0,10000,0);
        assertEquals(1000,onset);
        long previous=-1;
        for(int i=0;i<=20;i++){
            long t=clock.phraseTime(0,10000,i/20.0);
            assertTrue(t>=previous&&t>=0&&t<=10000);previous=t;
        }
        Sample4NarrationClock silent=new Sample4NarrationClock(new float[500]);
        assertFalse(silent.usable());assertEquals(2500,silent.phraseTime(0,10000,.25));
    }
    @Test public void numericSpeechWeightAndEarlierLabelReveal(){
        assertTrue(Sample4MotionPlan.speechWeight("50")>2);
        assertTrue(Sample4MotionPlan.speechWeight("1")>1);
        String script="अगर मैं तुम्हें बताऊँ कि सिर्फ 1 से 3 लाख रुपये लगाकर ऐसा बिजनेस शुरू कर सकते हो जिसमें हर महीने 50 हजार से 1 लाख तक की कमाई हो जाए… और वो भी पानी बेचकर?";
        LocalFinalEditPlan.Scene scene=new LocalFinalEditPlan.Scene(1,0,12500,8000);
        Sample4MotionPlan.Page page=Sample4MotionPlan.create(scene,script);
        for(Sample4MotionPlan.Beat b:page.beats){
            long target=Sample4MotionPlan.phraseTarget(scene,script,b.offset);
            assertEquals(Math.max(b.start,Math.min(target,b.fillEnd)),b.labelAt);
            assertTrue(b.start<=b.labelAt);
        }
        assertTrue(Sample4MotionPlan.phraseTarget(scene,script,script.indexOf("हर महीने"))>
            Sample4MotionPlan.phraseTarget(scene,script,script.indexOf("सिर्फ")));
    }
    @Test public void pauseOnsetSnapsOnlyWithinBoundedWindow(){
        float[] rms=new float[500];Arrays.fill(rms,.2f);Arrays.fill(rms,240,250,0);
        Sample4NarrationClock clock=new Sample4NarrationClock(rms);
        long base=clock.phraseTime(0,10000,.5),onset=clock.phraseOnset(0,10000,.5);
        assertEquals(5000,onset);assertTrue(Math.abs(onset-base)<=240);
        long far=clock.phraseTime(0,10000,.2);
        assertEquals(far,clock.phraseOnset(0,10000,.2));
    }
    @Test public void largerIconGeometryReservesRealLabelSpace(){
        for(int n:new int[]{1,3,5,8}){
            float cell=1832f/Math.min(n,5);
            float width=Sample4PagePlan.iconWidth(n,cell);
            assertTrue(width<=cell*.9f+.01f);
            if(n>1)assertTrue(width>cell*.83f);
            float rowH=n==8?400:800,top=222,maxLabelHeight=n==8?100:150;
            float baseline=Sample4PagePlan.rowBaseline(top,rowH,maxLabelHeight);
            float height=Sample4PagePlan.iconHeight(rowH,top,baseline);
            assertTrue(baseline-height>=top);
            assertTrue(baseline+maxLabelHeight+53<=top+rowH+.01f);
        }
    }
    @Test public void newTopicUsesAdaptiveSlotAndExactText(){
        String script="सौर पैनल से बिजली बनती है।";
        Sample4MotionPlan.Page p=Sample4ArtworkSlots.preview(script);
        assertEquals(1,p.beats.size());assertTrue(p.beats.get(0).adaptive);
        assertEquals(script,p.beats.get(0).label);
        assertTrue(Sample4ArtworkSlots.instruction(script).contains("Cell 1 meaning: "+script));
        assertTrue(Sample4ArtworkSlots.needsArtwork(p));
        assertTrue(Sample4ArtworkSlots.needsArtwork(Sample4ArtworkSlots.preview("भाई सुनो…")));
        assertTrue(Sample4ArtworkSlots.needsArtwork(Sample4ArtworkSlots.preview("सौर ऊर्जा")));
        String clauses="सूरज से ऊर्जा मिलती है। पैनल बिजली बनाते हैं।";
        Sample4MotionPlan.Page multi=Sample4ArtworkSlots.preview(clauses);
        assertEquals(2,multi.beats.size());
        assertEquals(clauses,multi.beats.stream().map(b->b.label).collect(Collectors.joining(" ")));
        assertTrue(multi.beats.stream().allMatch(b->b.adaptive));
    }
    @Test public void mixedKnownAndUnknownTopicsKeepTheirOwnSlots(){
        String script="सौर पैनल लगाएँ, ग्राहक से बात करें।";
        Sample4MotionPlan.Page p=Sample4ArtworkSlots.preview(script);
        assertEquals(2,p.beats.size());assertTrue(p.beats.get(0).adaptive);
        assertEquals("सौर पैनल लगाएँ",p.beats.get(0).label);
        assertEquals(Sample4RecoveryPlan.Icon.CUSTOMER,p.beats.get(1).icon);
        String prompt=Sample4ArtworkSlots.instruction(script);
        assertTrue(prompt.contains("2-column by 1-row"));
        assertTrue(prompt.indexOf("सौर पैनल लगाएँ")<prompt.indexOf("ग्राहक"));
        // Production prompts retain independent artwork for each ordered beat.
        assertTrue(prompt.contains("Never combine multiple cells into one continuous scene"));
        assertTrue(prompt.contains("10 percent of the cell width"));
        assertTrue(prompt.contains("no shared props, cables, walls, floor lines, shadows or outlines"));
        assertTrue(prompt.contains("one separate whole illustration per cell"));
        assertTrue(prompt.contains("native Hindi label can appear directly underneath"));
        assertTrue(Sample4ArtworkSlots.needsArtwork(Sample4ArtworkSlots.preview("सौर पैनल लगाने में 50 हजार रुपये का निवेश करें")));
    }
    @Test public void sourceSheetRejectsEmptyMergedAndColoredBackground(){
        int w=320,h=180;int[] pixels=new int[w*h];Arrays.fill(pixels,0xffffffff);
        assertTrue(Sample4ArtworkSlots.inspect(pixels,w,h,2).isEmpty());
        // Isolated ink in each cell; crop bounds must follow the actual shape.
        for(int cell=0;cell<2;cell++)for(int y=50;y<130;y++)for(int x=cell*160+40;x<cell*160+120;x++)pixels[y*w+x]=0xff264767;
        List<Sample4ArtworkSlots.Bounds> bounds=Sample4ArtworkSlots.inspect(pixels,w,h,2);
        assertEquals(2,bounds.size());assertTrue(bounds.get(0).l>0);assertTrue(bounds.get(1).l>160);
        for(int y=60;y<120;y++)for(int x=100;x<220;x++)pixels[y*w+x]=0xff264767;
        assertTrue(Sample4ArtworkSlots.inspect(pixels,w,h,2).isEmpty());
        Arrays.fill(pixels,0xff91d2e5);
        assertTrue(Sample4ArtworkSlots.inspect(pixels,w,h,2).isEmpty());
    }
    @Test public void unknownTopicAudioUsesOnlyActualVisuals(){
        String script="सौर पैनल से बिजली बनती है।";
        List<String> scripts=Collections.singletonList(script);
        LocalFinalEditPlan p=LocalFinalEditPlan.create(scripts,Collections.singletonList(8000L),8000);
        List<SoundEffectSynthesizer.SfxCue> rendered=LocalFinalVideoService.nativePageSfxCues(p,scripts,Collections.singleton(1));
        List<SoundEffectSynthesizer.SfxCue> fallback=LocalFinalVideoService.nativePageSfxCues(p,scripts);
        assertTrue(rendered.stream().anyMatch(c->c.reason.endsWith("color_label")));
        assertFalse(fallback.stream().anyMatch(c->c.reason.endsWith("sketch_component_fill")||c.reason.endsWith("sketch_reveal")));
        assertTrue(fallback.stream().anyMatch(c->c.reason.endsWith("headline")));
        for(SoundEffectSynthesizer.SfxCue c:rendered)assertEquals(.15f,c.volumeRatio,.0001f);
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

    @Test public void verifiedArtworkPreferredForKnownTopicsAsWell(){
        Sample4MotionPlan.Page p=Sample4ArtworkSlots.preview("CCTV कैमरे");
        assertTrue(p.beats.get(0).illustrationEligible());
        assertTrue(Sample4ArtworkSlots.needsArtwork(p));
        assertTrue(Sample4ArtworkSlots.instruction("CCTV कैमरे").contains("not generic pictograms"));
        assertTrue(Sample4PagePlan.isSketchMode("SAMPLE4_NATIVE_SKETCH_V8"));
        assertTrue(Sample4ArtworkSlots.needsArtwork(Sample4ArtworkSlots.preview("भाई सुनो…")));
    }
    @Test public void specificCctvTasksHaveIndependentMeaningAndIllustration(){
        String script="कैमरों की सफाई, वीडियो क्वालिटी चेक, वायरिंग की जांच, DVR या NVR की स्थिति, हार्ड डिस्क हेल्थ और रिकॉर्डिंग सेटिंग्स की जांच कर सकते हैं।";
        Sample4MotionPlan.Page p=Sample4ArtworkSlots.preview(script);
        assertEquals(Arrays.asList(Sample4RecoveryPlan.Icon.CCTV_CLEAN,Sample4RecoveryPlan.Icon.CCTV_VIEW,
            Sample4RecoveryPlan.Icon.CCTV_WIRING,Sample4RecoveryPlan.Icon.CCTV_RECORDER,
            Sample4RecoveryPlan.Icon.CCTV_STORAGE,Sample4RecoveryPlan.Icon.CCTV_RECORDER),
            p.beats.stream().map(b->b.icon).collect(Collectors.toList()));
        int last=-1;
        for(Sample4MotionPlan.Beat b:p.beats){
            assertTrue(script.contains(b.label));assertTrue(b.offset>last);last=b.offset;
            assertTrue(b.illustrationEligible());assertEquals(2,b.componentCount());
        }
    }
    @Test public void countStaysAttachedToItsSubjectAndRecordingVersusMobile(){
        String script="दुकान में 16 CCTV कैमरे लगे हैं। रिकॉर्डिंग बंद हो गई या मोबाइल में लाइव वीडियो दिखना बंद हो गया।";
        Sample4MotionPlan.Page p=Sample4ArtworkSlots.preview(script);
        assertTrue(p.beats.stream().anyMatch(b->b.icon==Sample4RecoveryPlan.Icon.CAMERA&&b.label.equals("16 CCTV कैमरे")));
        assertTrue(p.beats.stream().anyMatch(b->b.icon==Sample4RecoveryPlan.Icon.CCTV_RECORDER&&b.label.contains("बंद")));
        assertTrue(p.beats.stream().anyMatch(b->b.icon==Sample4RecoveryPlan.Icon.MOBILE&&b.label.contains("बंद")));
        assertFalse(p.beats.stream().anyMatch(b->b.label.equals("16")));
    }
    @Test public void lateKeywordNeverLeavesSeveralSecondsOfBlankCanvas(){
        String[] scripts={"मान लीजिए आपने किसी व्यक्ति को पहले एक सुविधा दी और उसके कुछ समय बाद वही ग्राहक फिर आया।",
            "सोचिए अगर आपको यह बात पहले समझ आती और फिर आप किसी दिन एक दुकान खोलते।",
            "भाई सुनो…","कैमरों की सफाई, वीडियो क्वालिटी चेक, वायरिंग की जांच"};
        for(String s:scripts)for(long span:new long[]{450,900,4000,8000,15000}){
            LocalFinalEditPlan.Scene scene=new LocalFinalEditPlan.Scene(2,6000,6000+span,8000);
            Sample4MotionPlan.Page p=Sample4MotionPlan.create(scene,s);
            assertTrue(!p.beats.isEmpty());
            if(p.heading.isEmpty()){
                assertTrue(p.beats.get(0).start-scene.start<=115);
                assertTrue(p.beats.get(0).labelAt-scene.start<=335);
            }else assertTrue(p.headingAt-scene.start<=115);
            assertEquals(1f,Sample4PagePlan.scroll(scene,scene.end-1),0f);
        }
    }
    @Test public void longerLabelsUseRoomierLayout(){
        String s="कैमरे, रिकॉर्डिंग बंद हो गई, मोबाइल में लाइव वीडियो दिखना बंद हो गया, ग्राहक, दुकान";
        Sample4MotionPlan.Page p=Sample4ArtworkSlots.preview(s);
        assertEquals(5,p.beats.size());
        assertEquals(3,Sample4PagePlan.layoutColumns(p.beats));
        assertEquals(5,Sample4ArtworkSlots.columns(p.beats.size())); // generated source grid is independent
    }
    private static void block(int[] a,int w,int l,int t,int r,int b){
        for(int y=t;y<b;y++)for(int x=l;x<r;x++)a[y*w+x]=0xff264767;
    }
    @Test public void unevenSourceArtKeepsAllOriginalPieces(){
        int w=640,h=360;int[] a=new int[w*h];Arrays.fill(a,0xffffffff);
        block(a,w,10,70,185,280);block(a,w,240,120,320,320);
        block(a,w,350,60,630,170);block(a,w,435,195,590,300);
        assertTrue(Sample4ArtworkSlots.inspect(a,w,h,3).isEmpty());
        Sample4ArtworkSlots.SourceLayout p=Sample4ArtworkSlots.sourceLayout(a,w,h,3);
        assertTrue(p.valid());assertTrue(Sample4ArtworkSlots.coversSource(a,w,h,p));
        assertTrue(p.parts.size()>=3);assertFalse(p.parts.stream().anyMatch(v->v.supplement));
    }
    @Test public void connectedActionArtNeverReplacedEvenWhenSeveralLabels(){
        int w=400,h=240;int[] a=new int[w*h];Arrays.fill(a,0xffffffff);block(a,w,10,40,390,200);
        Sample4ArtworkSlots.SourceLayout p=Sample4ArtworkSlots.sourceLayout(a,w,h,5);
        assertEquals(1,p.parts.size());assertFalse(p.parts.get(0).supplement);
        assertTrue(Sample4ArtworkSlots.coversSource(a,w,h,p));
    }
    @Test public void verifiedBlankAlignedCellAllowsSupplementOnlyThere(){
        int w=600,h=300;int[] a=new int[w*h];Arrays.fill(a,0xffffffff);
        block(a,w,40,60,160,240);block(a,w,440,60,560,240);
        Sample4ArtworkSlots.SourceLayout p=Sample4ArtworkSlots.sourceLayout(a,w,h,3);
        assertTrue(Sample4ArtworkSlots.coversSource(a,w,h,p));assertEquals(3,p.parts.size());
        assertTrue(p.parts.get(1).supplement);assertEquals(1,p.parts.get(1).beat);
        assertFalse(p.parts.get(0).supplement);assertFalse(p.parts.get(2).supplement);
    }
    @Test public void greetingCanRevealMultipleSourceIconsWithoutLosingAny(){
        int w=600,h=300;int[] a=new int[w*h];Arrays.fill(a,0xffffffff);
        for(int i=0;i<5;i++)block(a,w,20+i*115,100,90+i*115,200);
        Sample4ArtworkSlots.SourceLayout p=Sample4ArtworkSlots.sourceLayout(a,w,h,1);
        assertTrue(p.parts.size()>1);assertTrue(Sample4ArtworkSlots.coversSource(a,w,h,p));
        for(Sample4ArtworkSlots.Part part:p.parts)assertEquals(0,part.beat);
        Arrays.fill(a,0xffffffff);assertFalse(Sample4ArtworkSlots.sourceLayout(a,w,h,1).valid());
    }
    @Test public void artworkOcrIsAdvisoryAndReportsPossibleSourceText(){
        assertEquals("",Sample4RecoveryPlan.artworkOcrAdvisory("","",true));
        assertEquals("",Sample4RecoveryPlan.artworkOcrAdvisory("…","+",true));
        String one=Sample4RecoveryPlan.artworkOcrAdvisory("","1",true);
        assertTrue(one.contains("OCR only"));assertTrue(one.contains("Latin=1"));
        String word=Sample4RecoveryPlan.artworkOcrAdvisory("नमस्ते","CCTV",true);
        assertTrue(word.contains("नमस्ते"));assertTrue(word.contains("CCTV"));
        assertTrue(Sample4RecoveryPlan.artworkOcrAdvisory(null,null,false).contains("original artwork retained"));
    }

    @Test public void fiveNarrowGuttersKeepAllFiveSourceGroupsAndSeparateCues(){
        int w=1536,h=864;int[] a=new int[w*h];Arrays.fill(a,0xffffffff);
        // Equivalent geometry to the original Scene 12: every gutter is
        // smaller than 2.5% of the entire montage width, but fully white.
        int[][] rects={{47,284,323,583},{352,276,566,589},{599,308,868,579},
            {894,287,1204,596},{1231,285,1508,570}};
        for(int[] r:rects)block(a,w,r[0],r[1],r[2],r[3]);
        String script="आज के वीडियो में CCTV, सर्विस, कमाई, सर्विस पैकेज और ग्राहक।";
        LocalFinalEditPlan.Scene scene=new LocalFinalEditPlan.Scene(12,0,14000,8000);
        Sample4MotionPlan.Page page=Sample4MotionPlan.create(scene,script);
        assertEquals(5,page.beats.size());
        Sample4ArtworkSlots.SourceLayout layout=Sample4ArtworkSlots.sourceLayout(a,w,h,5);
        assertEquals(5,layout.parts.size());assertTrue(Sample4ArtworkSlots.coversSource(a,w,h,layout));
        Sample4SourceTimeline clock=Sample4SourceTimeline.create(scene,page,layout);
        for(int k=0;k<5;k++){
            assertEquals(k,layout.parts.get(k).beat);
            assertTrue(clock.reveals.get(k).start>=page.beats.get(k).start);
            if(k>0)assertTrue(clock.reveals.get(k).start>=clock.reveals.get(k-1).end);
            assertTrue(clock.reveals.get(k).end<=Sample4PagePlan.scrollStart(scene));
            assertEquals(1f,clock.reveals.get(k).progress(Sample4PagePlan.scrollStart(scene)),0f);
        }
        assertTrue(clock.reveals.get(4).start-clock.reveals.get(0).start>3000);
    }
    @Test public void severalOriginalPartsInOneBeatRevealWithoutOverlapping(){
        int w=600,h=300;int[] a=new int[w*h];Arrays.fill(a,0xffffffff);
        for(int i=0;i<5;i++)block(a,w,20+i*115,100,90+i*115,200);
        String script="नमस्कार!";
        LocalFinalEditPlan plan=LocalFinalEditPlan.create(Collections.singletonList(script),Collections.singletonList(8000L),8000L);
        LocalFinalEditPlan.Scene scene=plan.scenes.get(0);
        Sample4MotionPlan.Page page=Sample4MotionPlan.create(scene,script);
        Sample4ArtworkSlots.SourceLayout layout=Sample4ArtworkSlots.sourceLayout(a,w,h,1);
        Sample4SourceTimeline clock=Sample4SourceTimeline.create(scene,page,layout);
        assertTrue(layout.parts.size()>=4);
        assertTrue(Sample4ArtworkSlots.coversSource(a,w,h,layout));
        long prev=-1;
        Set<Long> events=new HashSet<>();events.add(Sample4PagePlan.scrollStart(scene));events.add(clock.labelAt[0]);
        for(Sample4SourceTimeline.Reveal r:clock.reveals){
            assertTrue(r.start>=prev);assertTrue(r.end<Sample4PagePlan.scrollStart(scene));prev=r.end;
            events.add(r.start);events.add(r.fillAt);
        }
        List<SoundEffectSynthesizer.SfxCue> cues=LocalFinalVideoService.nativePageSfxCues(plan,
            Collections.singletonList(script),Collections.singleton(1),Collections.singletonMap(1,clock));
        for(SoundEffectSynthesizer.SfxCue cue:cues){assertEquals(.15f,cue.volumeRatio,.0001f);assertTrue(events.contains(cue.timestampMs));}
        assertTrue(cues.size()>2);
    }
    @Test public void originalGeometryDeterminesLabelCenters(){
        Sample4ArtworkSlots.Bounds root=new Sample4ArtworkSlots.Bounds(0,0,1000,400);
        List<Sample4ArtworkSlots.Part> parts=Arrays.asList(
            new Sample4ArtworkSlots.Part(new Sample4ArtworkSlots.Bounds(10,10,220,300),0,false),
            new Sample4ArtworkSlots.Part(new Sample4ArtworkSlots.Bounds(340,10,500,300),1,false),
            new Sample4ArtworkSlots.Part(new Sample4ArtworkSlots.Bounds(800,10,990,300),2,false));
        Sample4ArtworkSlots.SourceLayout layout=new Sample4ArtworkSlots.SourceLayout(root,parts);
        LocalFinalEditPlan.Scene scene=new LocalFinalEditPlan.Scene(1,0,10000,8000);
        Sample4MotionPlan.Page page=Sample4MotionPlan.create(scene,"CCTV, सर्विस और कमाई।");
        assertEquals(3,page.beats.size());
        Sample4SourceTimeline clock=Sample4SourceTimeline.create(scene,page,layout);
        float[] centers=clock.labelCenters(0,3,120,1.6f,1920);
        assertTrue(centers[0]<centers[1]&&centers[1]<centers[2]);
        assertTrue(Math.abs(centers[1]-(120+420*1.6f))<25);
        assertTrue(centers[0]>52&&centers[2]<1868);
    }
    @Test public void headingDoesNotEndInIncompleteConnector(){
        assertEquals("मान लीजिए आपने",Sample4MotionPlan.completeLead("मान लीजिए आपने किसी"));
        assertEquals("लेकिन कुछ महीनों बाद",Sample4MotionPlan.completeLead("लेकिन कुछ महीनों बाद किसी"));
        assertEquals("आज के वीडियो में",Sample4MotionPlan.completeLead("आज के वीडियो में"));
        assertTrue(Sample4PagePlan.isSketchMode("SAMPLE4_NATIVE_SKETCH_V11"));
        assertTrue(Sample4PagePlan.isSketchMode("SAMPLE4_NATIVE_SKETCH_V12"));
    }

    @Test public void missingMiddleLabelSharesTheActualSourceColumn(){
        String script="CCTV इंस्टॉलेशन, तो वीडियो को अंत तक जरूर देखिए";
        LocalFinalEditPlan.Scene scene=new LocalFinalEditPlan.Scene(1,0,10000,8000);
        List<Sample4MotionPlan.Beat> beats=Arrays.asList(
            new Sample4MotionPlan.Beat(Sample4RecoveryPlan.Icon.CAMERA,"CCTV",0,100,800,220),
            new Sample4MotionPlan.Beat(Sample4RecoveryPlan.Icon.INSTALL,"इंस्टॉलेशन",5,2300,2800,2400),
            new Sample4MotionPlan.Beat(null,"तो वीडियो को अंत तक जरूर देखिए",18,6000,6800,6120,true));
        Sample4MotionPlan.Page page=new Sample4MotionPlan.Page("",0,beats);
        Sample4ArtworkSlots.SourceLayout layout=new Sample4ArtworkSlots.SourceLayout(
            new Sample4ArtworkSlots.Bounds(0,0,1000,420),Arrays.asList(
                new Sample4ArtworkSlots.Part(new Sample4ArtworkSlots.Bounds(20,0,430,410),0,false),
                new Sample4ArtworkSlots.Part(new Sample4ArtworkSlots.Bounds(550,80,990,390),2,false)));
        Sample4SourceTimeline clock=Sample4SourceTimeline.create(scene,page,layout);
        List<Sample4SourceTimeline.LabelGroup> groups=clock.labelGroups(page);
        assertEquals(2,groups.size());
        assertEquals(Arrays.asList(0,1),groups.get(0).beats);
        assertEquals(Collections.singletonList(2),groups.get(1).beats);
        assertEquals(225f,groups.get(0).center(),0f);
        assertEquals(410,groups.get(0).bottom);
    }
    @Test public void fullObjectPopNeverExpandsBeyondItsOwnSourceBounds(){
        assertEquals(0f,Sample4PagePlan.popOpacity(0),0f);
        assertEquals(1f,Sample4PagePlan.popOpacity(1),0f);
        assertEquals(1f,Sample4PagePlan.popScale(1),0f);
        assertEquals(1f,Sample4PagePlan.popFill(1),0f);
        float prev=0;
        for(int i=0;i<=100;i++){
            float q=i/100f,scale=Sample4PagePlan.popScale(q);
            assertTrue(scale>=prev&&scale<=1f);prev=scale;
        }
    }
    @Test public void popSoundsUseExactSharedSourceClockAndKeepFifteenPercent(){
        List<String> scripts=Collections.singletonList("CCTV, सर्विस, कमाई");
        LocalFinalEditPlan plan=LocalFinalEditPlan.create(scripts,Collections.singletonList(8000L),12000L);
        LocalFinalEditPlan.Scene scene=plan.scenes.get(0);
        Sample4MotionPlan.Page page=Sample4MotionPlan.create(scene,scripts.get(0));
        assertEquals(3,page.beats.size());
        Sample4ArtworkSlots.SourceLayout layout=new Sample4ArtworkSlots.SourceLayout(
            new Sample4ArtworkSlots.Bounds(0,0,900,300),Arrays.asList(
                new Sample4ArtworkSlots.Part(new Sample4ArtworkSlots.Bounds(0,0,200,300),0,false),
                new Sample4ArtworkSlots.Part(new Sample4ArtworkSlots.Bounds(350,0,550,300),1,false),
                new Sample4ArtworkSlots.Part(new Sample4ArtworkSlots.Bounds(700,0,900,300),2,false)));
        Sample4SourceTimeline timeline=Sample4SourceTimeline.create(scene,page,layout);
        List<SoundEffectSynthesizer.SfxCue> cues=LocalFinalVideoService.nativePageSfxCues(plan,scripts,
            Collections.singleton(1),Collections.singletonMap(1,timeline));
        List<Long> pops=cues.stream().filter(c->c.reason.endsWith("source_part_pop")).map(c->c.timestampMs).collect(Collectors.toList());
        assertEquals(timeline.reveals.stream().map(r->r.start).collect(Collectors.toList()),pops);
        for(SoundEffectSynthesizer.SfxCue cue:cues)assertEquals(.15f,cue.volumeRatio,.00001f);
        assertEquals(Sample4StyleProfile.SfxType.SWIPE,cues.get(cues.size()-1).type);
    }
    @Test public void eachSceneReservesARealBlankTailAtThirtyFps(){
        for(long span:new long[]{250,450,900,4000,12000}){
            LocalFinalEditPlan.Scene scene=new LocalFinalEditPlan.Scene(1,5000,5000+span,8000);
            assertTrue(Sample4PagePlan.blankTailMs(scene)>=50);
            assertEquals(1f,Sample4PagePlan.scroll(scene,scene.end-50),0f);
            assertEquals(0f,Sample4PagePlan.scroll(scene,Sample4PagePlan.scrollStart(scene)),0f);
        }
    }

    @Test public void nativeSceneSeamsFollowActiveSpeechInsteadOfWallTime(){
        // Two equal scripts, equal active speech, but a long pause and lead-in.
        float[] rms=new float[600];Arrays.fill(rms,50,200,.2f);Arrays.fill(rms,400,550,.2f);
        Sample4NarrationClock clock=new Sample4NarrationClock(rms);
        LocalFinalEditPlan plan=LocalFinalEditPlan.createNative(Arrays.asList("पहला कदम","पहला कदम"),12000,clock);
        LocalFinalEditPlan.Scene a=plan.scenes.get(0),b=plan.scenes.get(1);
        assertEquals(0,a.start);assertEquals(12000,b.end);
        assertEquals(a.end,b.start);assertTrue(a.end>=7800&&a.end<=8000);
        assertEquals(1000,a.speechStart());assertEquals(4000,a.speechEnd());
        assertEquals(8000,b.speechStart());assertEquals(11000,b.speechEnd());
        assertTrue(Sample4PagePlan.scrollStart(a)>=a.speechEnd());
        assertTrue(Sample4PagePlan.scrollStart(b)>=b.speechEnd());
    }
    @Test public void noPauseKeepsArtworkLateAndShortensExitWithoutChangingAudio(){
        float[] rms=new float[500];Arrays.fill(rms,.2f);
        LocalFinalEditPlan.Scene scene=LocalFinalEditPlan.createNative(
            Collections.singletonList("कोई भी नया व्यवसाय"),10000,new Sample4NarrationClock(rms)).scenes.get(0);
        assertEquals(10000,scene.end);assertEquals(10000,scene.speechEnd());
        assertTrue(Sample4PagePlan.scrollStart(scene)>=9700);
        assertEquals(1f,Sample4PagePlan.scroll(scene,scene.end-50),0f);
    }
    @Test public void densePhraseRevealsStayOrderedAndNearActiveSpeech(){
        String script="कैमरों की सफाई, वीडियो क्वालिटी चेक, वायरिंग की जांच, हार्ड डिस्क हेल्थ और रिकॉर्डिंग सेटिंग्स";
        float[] rms=new float[600];Arrays.fill(rms,.2f);Arrays.fill(rms,150,210,0);Arrays.fill(rms,570,600,0);
        LocalFinalEditPlan.Scene scene=LocalFinalEditPlan.createNative(Collections.singletonList(script),12000,new Sample4NarrationClock(rms)).scenes.get(0);
        Sample4MotionPlan.Page page=Sample4MotionPlan.create(scene,script);
        long previous=-1;
        for(Sample4MotionPlan.Beat beat:page.beats){
            assertTrue(beat.start>previous);
            long expected=Sample4MotionPlan.phraseTarget(scene,script,beat.offset);
            assertTrue(Math.abs(beat.start-expected)<=300);
            assertTrue(beat.fillEnd<Sample4PagePlan.scrollStart(scene));
            previous=beat.start;
        }
        assertTrue(Sample4PagePlan.scrollStart(scene)>=scene.speechEnd());
    }

    @Test public void verificationUsesSettledFramesEvenWithLateSpeechAndLongFade(){
        float[] rms=new float[340];Arrays.fill(rms,290,338,.2f);
        LocalFinalEditPlan.Scene scene=new LocalFinalEditPlan.Scene(14,0,6800,6800,new Sample4NarrationClock(rms));
        String script="CCTV, सर्विस, कमाई";
        Sample4MotionPlan.Page page=Sample4MotionPlan.create(scene,script);
        Sample4ArtworkSlots.SourceLayout layout=new Sample4ArtworkSlots.SourceLayout(
            new Sample4ArtworkSlots.Bounds(0,0,400,200),Arrays.asList(
                new Sample4ArtworkSlots.Part(new Sample4ArtworkSlots.Bounds(0,0,180,200),0,false),
                new Sample4ArtworkSlots.Part(new Sample4ArtworkSlots.Bounds(220,0,400,200),1,false)));
        Sample4SourceTimeline clock=Sample4SourceTimeline.create(scene,page,layout);
        List<Long> checks=Sample4PagePlan.visibleCheckTimes(scene,page,clock);
        assertFalse(checks.isEmpty());
        assertTrue(checks.get(0)>=Sample4PagePlan.firstSettledText(scene,page,clock));
        assertTrue(checks.get(checks.size()-1)>=Sample4PagePlan.lastSettledContent(scene,page,clock));
        assertTrue(checks.get(checks.size()-1)<Sample4PagePlan.scrollStart(scene));
        assertEquals(1f,Sample4PagePlan.scroll(scene,scene.end-25),0f);
    }
    @Test public void verifyAllScenesIncludingShortDensePagesAcrossFrameOffsets(){
        String script="कैमरों की सफाई, वीडियो क्वालिटी चेक, वायरिंग की जांच, हार्ड डिस्क हेल्थ और रिकॉर्डिंग सेटिंग्स";
        Random random=new Random(132);
        for(int i=0;i<120;i++){
            long start=random.nextInt(10000),span=250+random.nextInt(7000);
            float[] rms=new float[(int)((start+span+20)/20)];
            int from=(int)(start/20),until=(int)((start+span)/20);
            int lead=random.nextInt(Math.max(1,until-from-5));
            int voiced=5+random.nextInt(Math.max(1,until-from-lead-4));
            Arrays.fill(rms,from+lead,Math.min(until,from+lead+voiced),.2f);
            LocalFinalEditPlan.Scene scene=new LocalFinalEditPlan.Scene(14,start,start+span,span,new Sample4NarrationClock(rms));
            Sample4MotionPlan.Page page=Sample4MotionPlan.create(scene,script);
            List<Sample4ArtworkSlots.Part> parts=new ArrayList<>();
            int count=1+random.nextInt(9),n=page.beats.size();
            for(int j=0;j<count;j++)parts.add(new Sample4ArtworkSlots.Part(new Sample4ArtworkSlots.Bounds(j*100,0,(j+1)*100,100),Math.min(n-1,j*n/count),false));
            Sample4SourceTimeline clock=Sample4SourceTimeline.create(scene,page,new Sample4ArtworkSlots.SourceLayout(new Sample4ArtworkSlots.Bounds(0,0,count*100,100),parts));
            for(Sample4SourceTimeline source:Arrays.asList(null,clock)){
                List<Long> checks=Sample4PagePlan.visibleCheckTimes(scene,page,source);
                assertTrue(checks.get(0)>=Sample4PagePlan.firstSettledText(scene,page,source));
                assertTrue(checks.get(checks.size()-1)>=Sample4PagePlan.lastSettledContent(scene,page,source));
                assertTrue(checks.get(checks.size()-1)<Sample4PagePlan.scrollStart(scene));
                assertEquals(1f,Sample4PagePlan.scroll(scene,scene.end-25),0f);
            }
        }
    }
    @Test public void tinyNativeSceneStillHasMinimumVisualDuration(){
        LocalFinalEditPlan p=LocalFinalEditPlan.createNative(Arrays.asList("हाँ","यह एक बहुत लंबी स्क्रिप्ट है जिसके हर विषय के लिए अलग समय चाहिए"),1000,null);
        assertEquals(250,p.scenes.get(0).end);
        assertEquals(1000,p.duration);
        assertTrue(p.scenes.get(1).end-p.scenes.get(1).start>=250);
    }
}

