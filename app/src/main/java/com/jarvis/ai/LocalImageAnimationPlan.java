package com.jarvis.ai;

import java.util.ArrayList;
import java.util.List;

/** Deterministic timing and whitespace-aware reveal boundaries for original-image animation. */
final class LocalImageAnimationPlan {
    private LocalImageAnimationPlan() {}
    static final String MODE = "ORIGINAL_IMAGE_LOCAL";

    static int durationSeconds(String text, int requested) {
        if (requested == 4 || requested == 6 || requested == 8) return requested;
        int count = text == null ? 0 : text.trim().length();
        return count <= 28 ? 4 : count <= 90 ? 6 : 8;
    }

    /** Find safe vertical whitespace gaps. Never split a dense text panel to force more reveals. */
    static int[] revealCuts(int[] pixels, int w, int h) {
        if (pixels == null || w < 16 || h < 8 || pixels.length != w * h) return new int[]{Math.max(1,w)};
        int[] ink = new int[w];
        for (int y=0; y<h; y++) for (int x=0; x<w; x++) {
            int c = pixels[y*w+x], r=(c>>16)&255, g=(c>>8)&255, b=c&255;
            int low=Math.min(r,Math.min(g,b)), high=Math.max(r,Math.max(g,b));
            if (low < 165 || (low < 205 && high-low > 45)) ink[x]++;
        }
        List<Integer> cuts = new ArrayList<>();
        int gap=Math.max(3,w/80), minSpace=w/7, previous=0;
        for (int part=1; part<=3; part++) {
            int target=w*part/4, best=-1, dist=Integer.MAX_VALUE;
            for (int x=Math.max(previous+minSpace,Math.max(gap,target-w/10));
                 x<=Math.min(w-minSpace,Math.min(w-gap-1,target+w/10)); x++) {
                boolean blank=true;
                for (int q=x-gap;q<=x+gap;q++) if (ink[q]!=0) {blank=false; break;}
                if (blank && Math.abs(x-target)<dist) {best=x; dist=Math.abs(x-target);}
            }
            if (best >= 0) { cuts.add(best); previous=best; }
        }
        cuts.add(w);
        int[] out=new int[cuts.size()];
        for(int i=0;i<out.length;i++) out[i]=cuts.get(i);
        return out;
    }

    static int visibleWidth(int[] cuts, int sampleWidth, int frame, int totalFrames, int outputWidth) {
        if (cuts == null || cuts.length == 0 || sampleWidth <= 0 || totalFrames <= 0) return 0;
        double p=frame/(double)Math.max(1,totalFrames-1);
        if (p < .07 || p >= .99) return 0;
        if (p >= .63) return outputWidth;
        int index=Math.min(cuts.length-1,(int)((p-.07)/.56*cuts.length));
        return Math.min(outputWidth, Math.max(0, Math.round(outputWidth * cuts[index]/(float)sampleWidth)));
    }

    static float scrollFraction(int frame, int totalFrames) {
        double p=frame/(double)Math.max(1,totalFrames-1);
        if (p <= .78) return 0f;
        double t=Math.min(1.0,(p-.78)/.21);
        return (float)(t*t*(3-2*t));
    }
}
