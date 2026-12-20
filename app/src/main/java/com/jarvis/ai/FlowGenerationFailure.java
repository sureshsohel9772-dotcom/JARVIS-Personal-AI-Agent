package com.jarvis.ai;

import com.jarvis.ai.AutomationDriver.UiElementInfo;
import java.util.List;
import java.util.Locale;

/** Recognizes the native failed-generation detail, not text typed into a composer. */
final class FlowGenerationFailure {
    static final String FAILED = "Generation failed";
    static final String BUSY = "Flow high demand";
    static final String RETRY_ICON = "Flow high demand retry icon";
    static final String COOLDOWN = "GENERATION_RETRY_COOLDOWN";
    static final String ACTION_PENDING = "GENERATION_RETRY_ACTION_PENDING";
    static final String COMPOSER_READY = "GENERATION_RETRY_COMPOSER_READY";
    static final String REBUILD_READY = "GENERATION_RETRY_REBUILD_READY";
    static final int MAX_RETRIES = 2;

    private FlowGenerationFailure() {}

    private static String norm(String s) {
        return s == null ? "" : s.trim().toLowerCase(Locale.ROOT).replaceAll("\\s+", " ");
    }

    static String visualLabel(String s) {
        String n = norm(s);
        if (n.equals("generation failed") || n.startsWith("generation failed.") ||
            n.startsWith("generation failed you will be refunded")) return FAILED;
        if (n.equals("flow high demand") || n.contains("flow is experiencing high demand")
            || n.contains("flow is currently experiencing high demand")) return BUSY;
        if (n.equals("try again") || n.equals("retry") || n.equals("regenerate")) return s.trim();
        return "";
    }

    static boolean isFailed(List<UiElementInfo> elements) {
        if (elements == null || UiCheckHelper.findPromptInputField(elements) != null) return false;
        for (UiElementInfo e : elements) {
            if (e != null && !e.editable &&
                (FAILED.equals(visualLabel(e.text)) || FAILED.equals(visualLabel(e.contentDesc)))) return true;
        }
        return false;
    }

    static boolean isHighDemand(List<UiElementInfo> elements) {
        if (!isFailed(elements)) return false;
        for (UiElementInfo e : elements) {
            if (e != null && !e.editable &&
                (BUSY.equals(visualLabel(e.text)) || BUSY.equals(visualLabel(e.contentDesc)))) return true;
        }
        return false;
    }

    static boolean isRetryStage(String stage) {
        return COOLDOWN.equals(stage) || ACTION_PENDING.equals(stage);
    }

    private static boolean exactRetry(UiElementInfo e) {
        String t = norm(e.text), d = norm(e.contentDesc), id = norm(e.viewId);
        for (String v : new String[]{"retry","try again","retry generation","regenerate","reuse prompt",
            "reuse generation prompt","retry video","flow high demand retry icon"}) {
            if (v.equals(t) || v.equals(d)) return true;
        }
        return id.matches(".*(?:/|:|_)(?:retry|retry_generation|regenerate|reuse_prompt)(?:_button|_btn|_icon)?$");
    }

    static UiElementInfo findRetryControl(List<UiElementInfo> elements) {
        if (!isHighDemand(elements) || FlowDownloadRecovery.isHome(elements)
            || FlowDownloadRecovery.isProjectLibrary(elements)) return null;
        UiElementInfo best = null, anchor = null;
        int width = 0;
        for (UiElementInfo e : elements) {
            if (e == null) continue;
            width = Math.max(width,e.right);
            if (!e.editable && (BUSY.equals(visualLabel(e.text)) || BUSY.equals(visualLabel(e.contentDesc)))) anchor=e;
            if (e.editable || !e.enabled || !exactRetry(e)) continue;
            if (best != null && !overlaps(best,e)) return null;
            if (best == null || (e.clickable && !best.clickable)) best=e;
        }
        if (best != null) return best;
        // Native detail on Android 16 can expose only an unlabeled clickable square.
        // It must be unique and just below the high-demand message on the right.
        if (anchor == null || width < 200 || anchor.bottom <= anchor.top) return null;
        for (UiElementInfo e : elements) {
            if (e == null || e.editable || !e.enabled || !e.clickable || e.scrollable
                || !norm(e.text).isEmpty() || !norm(e.contentDesc).isEmpty()) continue;
            int w=e.right-e.left,h=e.bottom-e.top;
            if (e.left < .78*width || e.top < anchor.bottom || e.top > anchor.bottom+.22*width
                || w < .045*width || w > .16*width || h < .045*width || h > .16*width
                || Math.abs(w-h) > .035*width) continue;
            if (best != null && !overlaps(best,e)) return null;
            best=e;
        }
        return best;
    }

    private static boolean overlaps(UiElementInfo a,UiElementInfo b) {
        return Math.min(a.right,b.right)>Math.max(a.left,b.left)
            && Math.min(a.bottom,b.bottom)>Math.max(a.top,b.top);
    }

    /** OCR-anchored bright retry glyph on the failed detail. Never a fixed screen tap. */
    static int[] retryGlyph(FlowDownloadVisualControls.Pixels pixels, int width, int height, int messageBottom) {
        if(width<200 || height<500 || messageBottom<height*.32 || messageBottom>height*.8) return null;
        int l=width,r=0,t=height,b=0,count=0;
        int start=Math.max(0,messageBottom+(int)(width*.025)),end=Math.min(height-1,messageBottom+(int)(width*.23));
        for(int y=start;y<end;y++) for(int x=(int)(width*.865);x<(int)(width*.985);x++) {
            int c=pixels.get(x,y),g=(((c>>16)&255)*3+((c>>8)&255)*6+(c&255))/10;
            if(g<185) continue;
            l=Math.min(l,x);r=Math.max(r,x);t=Math.min(t,y);b=Math.max(b,y);count++;
        }
        int w=r-l+1,h=b-t+1;
        if(w<width*.022 || w>width*.065 || h<width*.022 || h>width*.065
            || Math.abs(w-h)>width*.027 || count<w*h*.13 || count>w*h*.70) return null;
        // Curved left arrow: the upper portion is on the right, and lower portion reaches left.
        int upperLeft=0,upperRight=0,lowerLeft=0;
        for(int y=t;y<=b;y++) for(int x=l;x<=r;x++) {
            int c=pixels.get(x,y),g=(((c>>16)&255)*3+((c>>8)&255)*6+(c&255))/10;
            if(g<185) continue;
            if(y<t+h*.45 && x<l+w*.33) upperLeft++;
            if(y<t+h*.45 && x>l+w*.50) upperRight++;
            if(y>t+h*.48 && x<l+w*.40) lowerLeft++;
        }
        if(upperRight<3 || lowerLeft<3 || upperLeft>lowerLeft/2) return null;
        return new int[]{l,t,r+1,b+1};
    }
}
