package com.jarvis.ai;

import java.util.List;
import java.util.Locale;

/** Pure guards for the latest, verified scene's collapsed outgoing message and viewport recovery. */
final class WhatsAppSubmittedTurn {
    private WhatsAppSubmittedTurn() {}
    static String normalize(CharSequence value) {
        return value == null ? "" : value.toString().replaceAll("\\p{Cf}", "")
            .replace('\u00a0', ' ').replaceAll("\\s+", " ").trim();
    }
    static boolean readMoreLabel(CharSequence value) {
        String s=normalize(value).toLowerCase(Locale.ROOT);
        return s.equals("read more") || s.equals("और पढ़ें");
    }
    /** Returns an exact or uniquely identified explicit truncated prefix, never a fuzzy match. */
    static boolean matches(String expected,CharSequence shown,boolean adjacentReadMore,List<String> prompts) {
        String p=normalize(expected),v=normalize(shown);
        if(p.isEmpty()||v.isEmpty())return false;
        if(p.equals(v))return true;
        String lower=v.toLowerCase(Locale.ROOT);
        boolean marker=lower.endsWith("read more")||v.endsWith("और पढ़ें");
        if(marker){
            int n=lower.endsWith("read more")?"read more".length():"और पढ़ें".length();
            v=v.substring(0,v.length()-n).trim();
        }
        boolean ellipsis=v.endsWith("…")||v.endsWith("...");
        if(ellipsis)v=v.replaceFirst("(?:\\.\\.\\.|…)$","").trim();
        // Need an explicit collapsed-message marker (including separate clickable Read more).
        if(!marker&&!ellipsis&&!adjacentReadMore)return false;
        // A generic opening style is shared across scenes. Match enough exact text AND
        // require this prefix to uniquely identify a scene in the saved prompt list.
        if(v.length()<350||v.length()>=p.length()||!p.startsWith(v)||prompts==null)return false;
        int matching=0;
        for(String candidate:prompts)if(normalize(candidate).startsWith(v)&&++matching>1)return false;
        return matching==1;
    }
    /** OCR can append the UI timestamp below Read more. Strip only the
     * explicit collapse marker and anything following it, never fuzzy text. */
    static boolean matchesOcr(String expected,String shown,List<String> prompts){
        String v=normalize(shown);
        if(matches(expected,v,false,prompts))return true;
        int label=v.toLowerCase(Locale.ROOT).indexOf("read more");
        if(label>=350&&matches(expected,v.substring(0,label)+" Read more",false,prompts))return true;
        int dots=Math.max(v.lastIndexOf("..."),v.lastIndexOf("…"));
        return dots>=350&&matches(expected,v.substring(0,dots)+"...",false,prompts);
    }
    static boolean keyboardAdjacent(int w,int h,int composerBottom,int imeTop){
        return w>0&&h>0&&imeTop>0&&imeTop<h&&composerBottom>0
            &&composerBottom<=imeTop+w/30&&imeTop-composerBottom<=w/6;
    }
    /** Bounded swipe distance toward the artwork, preserving the current bubble's bottom. */
    static int newerScrollDistance(int w,int headerBottom,int promptBottom,int composerTop){
        if(w<=0||promptBottom<=headerBottom||composerTop<=promptBottom)return 0;
        int available=composerTop-promptBottom;
        if(available>=Math.round(w*.63f))return 0;
        int distance=Math.min(Math.round(w*.36f),Math.min(Math.round(w*.66f)-available,
            promptBottom-headerBottom-Math.round(w*.20f)));
        return distance>=Math.round(w*.12f)?distance:0;
    }
}