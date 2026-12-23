package com.jarvis.ai;

import java.util.*;

/** Local recovery never uses OCR-rejected artwork, and never generates letters or numbers. */
final class Sample4RecoveryPlan {
    enum Icon { ROADMAP, INVESTMENT, EARNINGS, WARNING, CALENDAR, WATER, PURIFIER,
        CAMERA, TOOLS, CUSTOMER, STORE, DECORATION, CCTV_CLEAN, CCTV_VIEW, CCTV_WIRING, CCTV_STORAGE, CCTV_RECORDER, MOBILE, PHONE, INSTALL, CONTRACT }
    private Sample4RecoveryPlan(){}
    static boolean rejectsArtwork(String hindi,String latin,boolean allGroupsHaveInk){
        return !allGroupsHaveInk||hasText(hindi)||hasText(latin);
    }
    private static boolean hasText(String s){return s!=null&&s.codePoints().anyMatch(Character::isLetterOrDigit);}
    /** OCR can mistake equipment details, keypad buttons and line art for characters.
     * Keep the original artwork; report the signal separately instead of claiming it is proved text. */
    static String artworkOcrAdvisory(String hindi,String latin,boolean available){
        if(!available)return "OCR unavailable or incomplete; original artwork retained";
        if(!hasText(hindi)&&!hasText(latin))return "";
        return "Possible source text (OCR only; inspect artwork): Hindi="+ocrSnippet(hindi)+"; Latin="+ocrSnippet(latin);
    }
    /**
     * Conservative check: returns true only when OCR advisory reported substantial embedded
     * text (not an OCR-unavailable note or stray 1-2 character line-art false positive).
     */
    static boolean hasConfirmedEmbeddedText(String warning) {
        if (warning == null || warning.isEmpty()) return false;
        if (!warning.startsWith("Possible source text")) return false;
        int alphaNum = 0;
        String payload = warning.replace("Possible source text (OCR only; inspect artwork):", "")
            .replace("Hindi=", "").replace("Latin=", "").replace("none", "").replace(";", " ");
        for (int i = 0; i < payload.length(); ) {
            int cp = payload.codePointAt(i);
            if (Character.isLetterOrDigit(cp)) alphaNum++;
            i += Character.charCount(cp);
        }
        return alphaNum >= 12;
    }
    private static String ocrSnippet(String text){
        if(text==null||!hasText(text))return "none";
        String clean=text.replaceAll("[\\p{Cntrl}\\s]+"," ").trim();
        return clean.length()>100?clean.substring(0,100)+"…":clean;
    }
    static List<Icon> icons(String exactLabel) {
        String s=exactLabel.toLowerCase(Locale.ROOT);
        Map<Icon,Integer> hits=new EnumMap<>(Icon.class);
        hit(hits,s,Icon.ROADMAP,"रास्ता","रोडमैप","roadmap");
        hit(hits,s,Icon.INVESTMENT,"निवेश","लगता","लगाकर","पूंजी","पूँजी","खर्च","investment");
        hit(hits,s,Icon.EARNINGS,"कमाई","कमाता","कमाने","मुनाफ","लाभ","income","profit","revenue");
        hit(hits,s,Icon.WARNING,"गलती","जोखिम","warning","risk");
        hit(hits,s,Icon.CALENDAR,"ब्रेक-ईवन","ब्रेक ईवन","महीने","महीना","साल","वार्षिक","break-even","month","year");
        hit(hits,s,Icon.WATER,"पानी","वॉटर","water");
        hit(hits,s,Icon.PURIFIER,"प्यूरीफायर","प्यूरिफायर","purifier","ro ");
        hit(hits,s,Icon.CAMERA,"कैमरा","कैमर","cctv","dvr","nvr");
        hit(hits,s,Icon.TOOLS,"मेंटेनेंस","सफाई","वायरिंग","maintenance","मरम्मत","सर्विस");
        hit(hits,s,Icon.CUSTOMER,"ग्राहक","customer","client");
        hit(hits,s,Icon.STORE,"दुकान","स्टोर","store");
        hit(hits,s,Icon.DECORATION,"बैलून","बलून","गुब्बार","decoration","सजावट");
        if(!hits.containsKey(Icon.INVESTMENT)&&!hits.containsKey(Icon.EARNINGS))
            hit(hits,s,Icon.INVESTMENT,"रुपये","रुपए","लाख","हजार","₹","पैसे");
        List<Icon> result=new ArrayList<>(hits.keySet());
        result.sort(Comparator.comparingInt(hits::get));
        return result;
    }
    private static void hit(Map<Icon,Integer> hits,String s,Icon icon,String... words){
        int best=Integer.MAX_VALUE;
        for(String word:words){int pos=s.indexOf(word);if(pos>=0)best=Math.min(best,pos);}
        if(best!=Integer.MAX_VALUE)hits.put(icon,best);
    }
}
