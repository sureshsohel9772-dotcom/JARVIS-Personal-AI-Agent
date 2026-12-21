package com.jarvis.ai;

import java.util.*;

/** Geometry and clock for the native, text-safe Sample 4 final infographic. */
final class Sample4PagePlan {
    static final String MODE = "SAMPLE4_NATIVE_SKETCH_V14";
    static boolean isSketchMode(String mode){return MODE.equals(mode)||"SAMPLE4_NATIVE_SKETCH_V4".equals(mode)||"SAMPLE4_NATIVE_SKETCH_V5".equals(mode)||"SAMPLE4_NATIVE_SKETCH_V6".equals(mode)||"SAMPLE4_NATIVE_SKETCH_V7".equals(mode)||"SAMPLE4_NATIVE_SKETCH_V8".equals(mode)||"SAMPLE4_NATIVE_SKETCH_V9".equals(mode)||"SAMPLE4_NATIVE_SKETCH_V10".equals(mode)||"SAMPLE4_NATIVE_SKETCH_V11".equals(mode)||"SAMPLE4_NATIVE_SKETCH_V12".equals(mode)||"SAMPLE4_NATIVE_SKETCH_V13".equals(mode);}
    static boolean isNativeMode(String mode){return isSketchMode(mode)||"SAMPLE4_NATIVE_ARTWORK_V3".equals(mode)||"SAMPLE4_NATIVE_ARTWORK_V2".equals(mode);}
    static final int WIDTH = 1920, HEIGHT = 1080;
    static final int DOT_SPACING = 42;
    static final float TRACE_FRACTION = .55f;
    static final long FADE_MS = 160;
    private Sample4PagePlan() {}

    static boolean textOnly(String script) {
        String shortText=LocalFinalEditPlan.normalize(script).replaceAll("[\\p{P}…]+$","").trim();
        return shortText.matches("(?i)भाई सुनो|सुनो|सुनिए|जी हाँ|जी हां|हाँ|हां|दोस्तों|नमस्कार|धन्यवाद|स्वागत है|अब सुनिए|hello|hi|thank you");
    }

    // Use the exact script words; no generated summaries, spelling fixes or dropped numbers.
    static List<String> groups(String script) {
        List<String> groups = new ArrayList<>(LocalFinalEditPlan.chunks(script));
        while (groups.size() > 4) {
            int best = 0;
            for (int i = 1; i < groups.size() - 1; i++)
                if (groups.get(i).length() + groups.get(i+1).length() <
                    groups.get(best).length() + groups.get(best+1).length()) best = i;
            groups.set(best, groups.get(best) + " " + groups.remove(best+1));
        }
        return groups;
    }

    static long transitionMs(LocalFinalEditPlan.Scene scene) {
        long span=scene.end-scene.start;
        if(scene.clock==null)return Math.min(420,Math.max(100,span/7));
        // Prioritize holding the complete page through the spoken phrase.
        // If there is no usable pause, only a short exit can fit without altering the narration.
        long quiet=Math.max(0,scene.end-scene.speechEnd());
        long desired=Math.max(220,Math.min(620,quiet));
        return Math.min(desired,Math.max(100,span/4));
    }
    static long blankTailMs(LocalFinalEditPlan.Scene scene){
        return Math.min(90,Math.max(50,transitionMs(scene)/5));
    }
    static long scrollStart(LocalFinalEditPlan.Scene scene) {
        return scene.end-transitionMs(scene);
    }
    static List<Long> revealTimes(LocalFinalEditPlan.Scene scene, List<String> groups) {
        List<Long> result = new ArrayList<>();
        int n = groups.size();
        if(n==0)return result;
        long span=scene.end-scene.start;
        long first=scene.start+Math.min(180,span/12);
        long last=Math.max(first,scrollStart(scene)-Math.min(400,span/6));
        long total=0, used=0;
        for(String group:groups)total+=LocalFinalEditPlan.weight(group);
        long gap=n<=1?0:Math.min(Sample4StyleProfile.MIN_REVEAL_GAP_MS,(last-first)/(n-1));
        for(int i=0;i<n;i++){
            long ideal=first+Math.round((last-first)*used/(double)Math.max(1,total));
            long lower=i==0?first:result.get(i-1)+gap;
            long upper=last-(n-1-i)*gap;
            result.add(Math.max(lower,Math.min(ideal,upper)));
            used+=LocalFinalEditPlan.weight(groups.get(i));
        }
        return result;
    }
    /** Each independently drawn component resolves in sequence, not as one global fade. */
    static float partProgress(float progress,int part,int count){
        if(count<1||part<0||part>=count)throw new IllegalArgumentException("Invalid sketch part");
        return Math.max(0f,Math.min(1f,progress*count-part));
    }
    /** Keep gutters for connectors, and use more of the page for the actual artwork. */
    static int layoutColumns(List<Sample4MotionPlan.Beat> beats){
        int n=beats.size();
        if(n>=4&&n<=5&&beats.stream().anyMatch(b->b.label.length()>38))return 3;
        return Sample4ArtworkSlots.columns(n);
    }
    static float iconWidth(int count,float cell){return count==1?Math.min(1120,cell*.90f):cell*(count<=3?.87f:.84f);}
    // The intro is intentionally blank for a few frames, never several seconds.
    static long firstReveal(LocalFinalEditPlan.Scene scene){
        long intro=scene.start+Math.min(115,Math.max(20,(scene.end-scene.start)/12));
        return Math.min(scrollStart(scene)-1,Math.max(intro,scene.speechStart()));
    }
    static float rowBaseline(float top,float rowHeight,float maxLabelHeight){
        return top+Math.max(rowHeight*.32f,Math.min(rowHeight*.72f,rowHeight-maxLabelHeight-53));
    }
    static float iconHeight(float rowHeight,float top,float baseline){
        return Math.max(1,Math.min(rowHeight*.69f,baseline-top-12));
    }
    static float ease(float t) {
        t=Math.max(0f,Math.min(1f,t));
        return t*t*(3f-2f*t);
    }
    // A short local pop, never an expanding or shaking whole-page camera.
    static float popScale(float q){
        return .86f+.14f*ease(q/.64f);
    }
    static float popOpacity(float q){return ease(q/.40f);}
    static float popFill(float q){return ease((q-TRACE_FRACTION)/(1-TRACE_FRACTION));}
    static float scroll(LocalFinalEditPlan.Scene scene,long timeMs) {
        // Reach a genuinely blank frame before the next scene, including the final scene.
        return ease((timeMs-scrollStart(scene))/(float)Math.max(1,transitionMs(scene)-blankTailMs(scene)));
    }
}


