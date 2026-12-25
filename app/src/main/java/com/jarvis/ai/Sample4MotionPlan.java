package com.jarvis.ai;

import java.util.*;
import java.util.regex.*;

/** Deterministic script-sourced beats. A label is always an exact contiguous source excerpt. */
final class Sample4MotionPlan {
    static final class Beat {
        final Sample4RecoveryPlan.Icon icon;
        final String label;
        final int offset;
        final boolean adaptive;
        final long start, fillEnd, labelAt, phraseEnd;
        final String alignmentSource;
        final long spokenStartMs, spokenEndMs, syncErrorMs, semanticCueMs;
        final double matchConfidence;
        final int orderedStartIdx, orderedEndIdx;
        Beat(Sample4RecoveryPlan.Icon i,String l,int o,long s,long f,long t){
            this(i,l,o,s,f,t,false);
        }
        Beat(Sample4RecoveryPlan.Icon i,String l,int o,long s,long f,long t,boolean a){
            this(i,l,o,s,f,t,a,f);
        }
        Beat(Sample4RecoveryPlan.Icon i,String l,int o,long s,long f,long t,boolean a,long pe){
            this(i,l,o,s,f,t,a,pe,Sample4WordSyncPlan.MODE_ACOUSTIC_PAUSE_ASSISTED,s,pe,0L,0.0,-1,-1);
        }
        Beat(Sample4RecoveryPlan.Icon i,String l,int o,long s,long f,long t,boolean a,long pe,
             String alignSrc,long spokenStart,long spokenEnd,long syncErr){
            this(i,l,o,s,f,t,a,pe,alignSrc,spokenStart,spokenEnd,syncErr,0.0,-1,-1);
        }
        Beat(Sample4RecoveryPlan.Icon i,String l,int o,long s,long f,long t,boolean a,long pe,
             String alignSrc,long spokenStart,long spokenEnd,long syncErr,double conf){
            this(i,l,o,s,f,t,a,pe,alignSrc,spokenStart,spokenEnd,syncErr,conf,-1,-1);
        }
        Beat(Sample4RecoveryPlan.Icon i,String l,int o,long s,long f,long t,boolean a,long pe,
             String alignSrc,long spokenStart,long spokenEnd,long syncErr,double conf,
             int ordStart,int ordEnd){
            icon=i;label=l;offset=o;start=s;fillEnd=f;labelAt=t;adaptive=a&&i==null;phraseEnd=pe;
            alignmentSource=alignSrc==null?Sample4WordSyncPlan.MODE_ACOUSTIC_PAUSE_ASSISTED:alignSrc;
            spokenStartMs=spokenStart;spokenEndMs=Math.max(spokenStart,spokenEnd);syncErrorMs=Math.max(0L,syncErr);
            semanticCueMs=spokenStart;
            matchConfidence=Math.max(0.0,Math.min(1.0,Double.isFinite(conf)?conf:0.0));
            orderedStartIdx=ordStart;orderedEndIdx=ordEnd;
        }
        boolean usesVoskTiming(){
            return Sample4WordSyncPlan.MODE_VOSK_EXACT.equals(alignmentSource)
                || Sample4WordSyncPlan.MODE_HYBRID.equals(alignmentSource);
        }
        boolean illustrationEligible(){return icon!=null||adaptive;}
        boolean numeric(){return label.codePoints().anyMatch(Character::isDigit);}
        // Qualifier and emphasis remain exact substrings, styled on separate lines like the approved sample.
        String prefix(){
            for(String p:Arrays.asList("सिर्फ","हर महीने","और वो भी"))
                if(label.startsWith(p+" "))return p;
            return "";
        }
        String mainLabel(){String p=prefix();return p.isEmpty()?label:label.substring(p.length()+1);}
        boolean highlighted(){return numeric()||icon==Sample4RecoveryPlan.Icon.WATER&&label.contains("बेचकर");}
        int componentCount(){
            if(icon==null)return adaptive?1:0;
            switch(icon){
                case INVESTMENT: case WATER: case PURIFIER: case DECORATION:return 3;
                case EARNINGS:return prefix().equals("हर महीने")?2:1;
                case ROADMAP: case WARNING: case CAMERA: case TOOLS: case CUSTOMER: case STORE:
                case CCTV_CLEAN: case CCTV_VIEW: case CCTV_WIRING: case CCTV_STORAGE: case CCTV_RECORDER:
                case MOBILE: case PHONE: case INSTALL: case CONTRACT:return 2;
                default:return 1;
            }
        }
        long componentFillStart(int component){
            long a=componentStart(component);
            long b=component==componentCount()-1?fillEnd:componentStart(component+1);
            return a+Math.round((b-a)*Sample4PagePlan.TRACE_FRACTION);
        }
        long componentStart(int component){
            int count=componentCount();
            if(component<0||component>=count)throw new IllegalArgumentException("Invalid sketch component");
            return start+Math.round((fillEnd-start)*component/(double)count);
        }
    }
    static final class Page {
        final String heading;
        final long headingAt;
        final List<Beat> beats;
        Page(String h,long t,List<Beat> b){heading=h;headingAt=t;beats=Collections.unmodifiableList(b);}
    }
    private static final class Match {
        final Sample4RecoveryPlan.Icon icon;final String label;final int start,end;
        Match(Sample4RecoveryPlan.Icon i,String l,int s,int e){icon=i;label=l;start=s;end=e;}
    }
    private static final class Rule {
        final Sample4RecoveryPlan.Icon icon;final Pattern pattern;
        Rule(Sample4RecoveryPlan.Icon i,String p){icon=i;pattern=Pattern.compile(p,Pattern.CASE_INSENSITIVE|Pattern.UNICODE_CASE);}
    }
    private static Rule rule(Sample4RecoveryPlan.Icon i,String p){return new Rule(i,p);}
    private static final Sample4RecoveryPlan.Icon I=Sample4RecoveryPlan.Icon.INVESTMENT,
        E=Sample4RecoveryPlan.Icon.EARNINGS,C=Sample4RecoveryPlan.Icon.CALENDAR;
    private static final String NUM="[0-9०-९]+(?:[,.][0-9०-९]+)*";
    private static final String UNIT="(?:लाख|करोड़|करोड़|हज़ार|हजार|हज़ार|रुपये|रुपए|रुपया|रुपया|percent|thousand|lakh|crore|million|किलो|लीटर|प्रतिशत|%)";
    private static final String TIME="(?:महीने|महीना|माह|साल|वर्ष|दिन|घंटे|मिनट|months?|years?|days?)";
    private static final String AMOUNT="(?:₹\\s*)?"+NUM+"(?:\\s*"+UNIT+")?";
    private static final Pattern NUMBER=Pattern.compile("(?:सिर्फ\\s+|हर महीने\\s+)?"+AMOUNT+
        "(?:\\s*(?:से|[-–—]|to)\\s*"+AMOUNT+")?(?:\\s*(?:रुपये|रुपए|तक|"+TIME+"))?(?:\\s+में\\s+(?:ब्रेक[- ]ईवन|break[- ]even))?",
        Pattern.CASE_INSENSITIVE|Pattern.UNICODE_CASE);
    private static final Pattern HEADING=Pattern.compile("^(अगर मैं तुम्हें बताऊँ|अगर मैं आपको बताऊँ|अब जरा सोचिए[.…]*|अब ज़रा सोचिए[.…]*|दोस्तों[,!]?|भाई सुनो[.…]*|आज के वीडियो में|हाँ[!！]|हां[!！])");
    private static final List<Rule> RULES=Arrays.asList(
        rule(Sample4RecoveryPlan.Icon.PURIFIER,"(?:RO\\s+और\\s+)?(?:वॉटर|वाटर|water)\\s+(?:प्यूरीफायर|प्यूरिफायर|purifier)(?:\\s+बिजनेस[।!]?)?|(?:प्यूरीफायर|प्यूरिफायर|purifier|\\bRO\\b)"),
        rule(Sample4RecoveryPlan.Icon.ROADMAP,"पूरा रास्ता|रोडमैप|roadmap"),
        rule(I,"कितना लगता है|लगाकर|निवेश|पूँजी|पूंजी|खर्च|investment"),
        rule(E,"कितना कमाता है|(?:दोबारा\\s+)?कमाई|कमाने|मुनाफ[ाे]?|लाभ|income|profit|revenue"),
        rule(Sample4RecoveryPlan.Icon.WARNING,"कहाँ गलती होती है|कहां गलती होती है|गलती|जोखिम|risk|warning"),
        rule(Sample4RecoveryPlan.Icon.CONTRACT,"(?:एक साल का\\s+)?(?:मेंटेनेंस|सर्विस|maintenance|service)\\s+पैकेज|(?:निश्चित\\s+)?कॉन्ट्रैक्ट|अनुबंध|annual contract"),
        rule(C,"ब्रेक[- ]ईवन|break[- ]even|वार्षिक|मेंटेनेंस पैकेज|हर महीने|महीने|महीना|साल|month|year"),
        rule(Sample4RecoveryPlan.Icon.WATER,"(?:और वो भी\\s+)?पानी बेचकर[?？]?|पानी|वॉटर|वाटर|water"),
        rule(Sample4RecoveryPlan.Icon.CCTV_CLEAN,"(?:कैमरों|कैमरे)\\s+की\\s+सफाई|camera cleaning"),
        rule(Sample4RecoveryPlan.Icon.CCTV_VIEW,"वीडियो क्वालिटी चेक|वीडियो की जांच|वीडियो की जाँच|लाइव फीड|video quality check"),
        rule(Sample4RecoveryPlan.Icon.CCTV_WIRING,"वायरिंग की जांच|वायरिंग की जाँच|वायरिंग|केबल की जांच|wiring check|wiring"),
        rule(Sample4RecoveryPlan.Icon.CCTV_STORAGE,"हार्ड डिस्क हेल्थ|हार्ड डिस्क की (?:जांच|जाँच|स्थिति)|हार्ड डिस्क|hard disk|HDD"),
        rule(Sample4RecoveryPlan.Icon.CCTV_RECORDER,"DVR या NVR की स्थिति|DVR\\s*(?:या|और|/)\\s*NVR|रिकॉर्डिंग बंद हो गई|रिकॉर्डिंग सेटिंग्स|रिकॉर्डिंग|DVR|NVR"),
        rule(Sample4RecoveryPlan.Icon.MOBILE,"मोबाइल में लाइव वीडियो दिखना बंद हो गया|मोबाइल में लाइव वीडियो|मोबाइल पर लाइव वीडियो|मोबाइल|mobile phone"),
        rule(Sample4RecoveryPlan.Icon.PHONE,"फोन (?:आया|आएगा|करेगा|करता है|करेंगे|करें|किया|आता है|आए)|कॉल (?:आया|करता है|करेगा|करें)|फोन|call"),
        rule(Sample4RecoveryPlan.Icon.INSTALL,"इंस्टॉलेशन|इंस्टालेशन|इंस्टॉलेशन का पैसा|installation"),
        rule(Sample4RecoveryPlan.Icon.CAMERA,"कैमरे|कैमरा|कैमरों|CCTV"),
        rule(Sample4RecoveryPlan.Icon.TOOLS,"मेंटेनेंस|मरम्मत|सर्विस|maintenance"),
        rule(Sample4RecoveryPlan.Icon.CUSTOMER,"ग्राहक\\s+(?:बनाया|बनाना|मिलता है|से बात करें)|ग्राहक|customer|client"),
        rule(Sample4RecoveryPlan.Icon.STORE,"दुकान(?:[, ]+\\s*(?:स्कूल|विद्यालय|फैक्ट्री|फैक्टरी|कारखाना))?(?:\\s*(?:या|और)\\s*(?:स्कूल|विद्यालय|फैक्ट्री|फैक्टरी|कारखाना))?|स्कूल|फैक्ट्री|स्टोर|store"),
        rule(Sample4RecoveryPlan.Icon.DECORATION,"Balloon Decoration|Birthday Backdrop|Welcome Board|Ring Decoration|बैलून|गुब्बारे|सजावट|decoration")
    );
    private static boolean overlaps(List<Match> a,int s,int e){
        for(Match m:a)if(s<m.end&&e>m.start)return true;return false;
    }
    private static boolean contains(List<Match> a,Sample4RecoveryPlan.Icon i){for(Match m:a)if(m.icon==i)return true;return false;}
    private static boolean nearby(List<Match> a,Sample4RecoveryPlan.Icon i,int start,int end){
        for(Match m:a)if(m.icon==i&&Math.max(start-m.end,m.start-end)<70)return true;return false;
    }
    private static Sample4RecoveryPlan.Icon amountIcon(String label,String before,String after){
        String l=label.toLowerCase(Locale.ROOT);
        if(l.matches(".*"+TIME+".*")&&!l.startsWith("हर महीने"))return C;
        if(l.startsWith("हर महीने"))return E;
        // A date or count with no matching financial context is a text-only fact, not a currency icon.
        if(l.matches(".*(?:लाख|करोड़|करोड़|ह[ज़जज़]+ार|रुप|₹|lakh|crore|thousand|million).*")){
            Matcher earn=Pattern.compile("कमाई|कमाता|मुनाफ|लाभ|income|profit").matcher(after);
            Matcher invest=Pattern.compile("लगाकर|लगता|निवेश|खर्च|investment").matcher(after);
            int ep=earn.find()?earn.start():Integer.MAX_VALUE,ip=invest.find()?invest.start():Integer.MAX_VALUE;
            if(ep<ip)return E;if(ip<ep)return I;
            if(before.matches("(?s).*(हर महीने|कमाई|मुनाफ|लाभ|income|profit).*"))return E;
            return I;
        }
        return null;
    }
    // Numeric groups are spoken as words; UTF-16 count gives them unrealistically little time.
    // Devanagari combining signs are not independent consonants. This remains an estimate.
    static double speechWeight(String text){
        double sum=0;
        for(int i=0;i<text.length();){
            int cp=text.codePointAt(i);
            if(Character.isDigit(cp)){
                int j=i;
                while(j<text.length()&&Character.isDigit(text.codePointAt(j)))j+=Character.charCount(text.codePointAt(j));
                int digits=text.codePointCount(i,j);
                sum+=digits<=2?3.5:digits<=4?5.0:digits*1.5;
                i=j;continue;
            }
            int type=Character.getType(cp);
            if(type==Character.NON_SPACING_MARK||type==Character.COMBINING_SPACING_MARK)sum+=.35;
            else if(Character.isLetter(cp))sum+=1.0;
            else if(Character.isWhitespace(cp))sum+=.12;
            else if(cp==','||cp=='।'||cp=='…'||cp=='—'||cp=='!'||cp=='?')sum+=1.5;
            else sum+=.20;
            i+=Character.charCount(cp);
        }
        return sum;
    }
    static long phraseTarget(LocalFinalEditPlan.Scene scene,String text,int offset){
        double fraction=speechWeight(text.substring(0,Math.max(0,Math.min(offset,text.length()))))/Math.max(1,speechWeight(text));
        return scene.phraseOnset(fraction);
    }
    static String completeLead(String lead){
        String result=lead.trim();
        while(result.matches("(?s).*(?:^|\\s)(?:कि|किसी|कोई|एक|और|या|वह|उस|इस|के|की|का|से|को)$")){
            String next=result.replaceFirst("(?:^|\\s)(?:कि|किसी|कोई|एक|और|या|वह|उस|इस|के|की|का|से|को)$","").trim();
            if(next.equals(result))break;
            result=next;
        }
        return result;
    }
    /** Resolves a beat's actual spoken Vosk phrase span [startMs, endMs, matched, total, confMilli] if present. Returns null if no Vosk match. */
    private static long[] findBeatVoskSpan(
        String label,
        long estStartMs,
        long sceneStart,
        long sceneEnd,
        Map<String, Sample4WordSyncPlan.AlignedSpan> sceneWords,
        List<Sample4WordAlignmentStore.AlignedWordEntry> orderedWords
    ) {
        if ((sceneWords == null || sceneWords.isEmpty()) && (orderedWords == null || orderedWords.isEmpty())) {
            return null;
        }
        List<String> tokens = HindiScriptForcedAligner.tokenizeOriginal(label);
        if (tokens.isEmpty()) return null;
        List<Sample4WordSyncPlan.AlignedSpan> spans =
            Sample4WordSyncPlan.matchOrderedSpans(tokens, orderedWords, sceneWords, estStartMs);
        long minS = Long.MAX_VALUE, maxE = -1L;
        int matched = 0;
        double confSum = 0.0;
        for (Sample4WordSyncPlan.AlignedSpan sp : spans) {
            if (sp != null && sp.exactWord) {
                long s = Math.max(sceneStart, Math.min(sp.startMs, sceneEnd));
                long e = Math.max(s + 40L, Math.min(sp.endMs, sceneEnd));
                minS = Math.min(minS, s);
                maxE = Math.max(maxE, e);
                confSum += sp.confidence;
                matched++;
            }
        }
        if (matched == 0 || minS == Long.MAX_VALUE) return null;
        long confMilli = Math.round((confSum / matched) * 1000.0);
        return new long[]{minS, maxE, matched, tokens.size(), confMilli};
    }

    static Page create(LocalFinalEditPlan.Scene scene,String original){
        return create(scene, original, null, null, false);
    }

    static Page create(LocalFinalEditPlan.Scene scene,String original,
                       Map<String, Sample4WordSyncPlan.AlignedSpan> sceneWords){
        return create(scene, original, sceneWords, null, false);
    }

    static Page create(LocalFinalEditPlan.Scene scene,String original,
                       Map<String, Sample4WordSyncPlan.AlignedSpan> sceneWords,
                       List<Sample4WordAlignmentStore.AlignedWordEntry> orderedWords,
                       boolean isFinalScene){
        String s=LocalFinalEditPlan.normalize(original);
        long span=scene.end-scene.start;
        long authSpeechEnd=Sample4PagePlan.authoritativeSpeechEnd(scene, orderedWords);
        long first=Sample4PagePlan.firstReveal(scene);
        long scroll=Sample4PagePlan.scrollStart(scene, isFinalScene, authSpeechEnd);
        List<Match> matches=new ArrayList<>();
        String heading="";
        Matcher h=HEADING.matcher(s);
        if(h.find()&&h.end()<s.length()-2)heading=h.group();
        if(Sample4PagePlan.textOnly(s))matches.add(new Match(null,s,0,s.length()));
        else {
            Matcher m=NUMBER.matcher(s);
            while(m.find()){
                String label=m.group();
                String before=s.substring(Math.max(0,m.start()-35),m.start());
                String after=s.substring(m.end(),Math.min(s.length(),m.end()+48));
                Sample4RecoveryPlan.Icon amount=amountIcon(label,before,after);
                if(amount==null){
                    Matcher counted=Pattern.compile("^\\s+(?:(?:CCTV|सीसीटीवी)\\s+)?(?:कैमरे|कैमरा|कैमरों|cameras?)",Pattern.CASE_INSENSITIVE|Pattern.UNICODE_CASE).matcher(after);
                    if(counted.find()){
                        int end=m.end()+counted.end();
                        matches.add(new Match(Sample4RecoveryPlan.Icon.CAMERA,s.substring(m.start(),end),m.start(),end));
                        continue;
                    }
                }
                matches.add(new Match(amount,label,m.start(),m.end()));
            }
            for(Rule r:RULES){
                Matcher q=r.pattern.matcher(s);
                while(q.find()){
                    if(overlaps(matches,q.start(),q.end()))continue;
                    // An amount beat already supplies the nearby concept; don't repeat its verb.
                    if((r.icon==I||r.icon==E||r.icon==C)&&nearby(matches,r.icon,q.start(),q.end()))continue;
                    if(r.icon==Sample4RecoveryPlan.Icon.WATER&&contains(matches,Sample4RecoveryPlan.Icon.PURIFIER)
                        &&q.group().matches("(?i)वॉटर|वाटर|water"))continue;
                    if(contains(matches,r.icon)&&!q.group().contains(" ")&&r.icon!=Sample4RecoveryPlan.Icon.DECORATION)continue;
                    matches.add(new Match(r.icon,q.group(),q.start(),q.end()));
                }
            }
        }
        if(matches.isEmpty()){
            // The new subject gets its own exact script-derived illustration slots.
            // An OCR-screened source sheet supplies the art; if unavailable, only the text is used.
            int offset=0;
            for(String chunk:Sample4ArtworkSlots.adaptivePhrases(s)){
                int p=s.indexOf(chunk,offset);if(p<0)p=offset;
                matches.add(new Match(null,chunk,p,p+chunk.length()));offset=p+chunk.length();
            }
            heading="";
        }else if(!Sample4PagePlan.textOnly(s)){
            // Preserve previously unmatched independent clauses in mixed-topic scenes as well.
            // Do not turn incidental words inside an already covered clause into extra icons.
            Matcher clauses=Pattern.compile("[^,;।!?…—]+").matcher(s);
            while(clauses.find()&&matches.size()<8){
                int a=clauses.start(),b=clauses.end();
                while(a<b&&Character.isWhitespace(s.charAt(a)))a++;
                while(b>a&&Character.isWhitespace(s.charAt(b-1)))b--;
                if(a>=b||overlaps(matches,a,b))continue;
                String phrase=s.substring(a,b);
                if(phrase.equals(heading)||phrase.split(" ").length<3||phrase.length()>100)continue;
                matches.add(new Match(null,phrase,a,b));
            }
        }
        matches.sort(Comparator.comparingInt(a->a.start));
        // When only generic business keywords matched, preserve the otherwise missing subject.
        // This is especially important for e.g. a new product followed by its investment amount.
        if(!Sample4PagePlan.textOnly(s)&&heading.isEmpty()&&matches.size()<Sample4ArtworkSlots.MAX_SLOTS
            &&matches.stream().allMatch(m->m.icon!=null&&(m.icon==I||m.icon==E||m.icon==C
                ||m.icon==Sample4RecoveryPlan.Icon.CUSTOMER||m.icon==Sample4RecoveryPlan.Icon.STORE
                ||m.icon==Sample4RecoveryPlan.Icon.WARNING))){
            int at=0,bestA=-1,bestB=-1;
            for(int k=0;k<=matches.size();k++){
                int end=k<matches.size()?matches.get(k).start:s.length(),a=at,b=end;
                while(a<b&&(Character.isWhitespace(s.charAt(a))||",;—".indexOf(s.charAt(a))>=0))a++;
                while(b>a&&(Character.isWhitespace(s.charAt(b-1))||",;—।".indexOf(s.charAt(b-1))>=0))b--;
                if(b-a>=8&&b-a<=100&&s.substring(a,b).split(" ").length>=3&&(bestA<0||b-a>bestB-bestA)){
                    bestA=a;bestB=b;
                }
                if(k<matches.size())at=Math.max(at,matches.get(k).end);
            }
            if(bestA>=0){matches.add(new Match(null,s.substring(bestA,bestB),bestA,bestB));matches.sort(Comparator.comparingInt(a->a.start));}
        }
        // If a scene has a substantial spoken lead-in before the first visual keyword,
        // present a contiguous native title rather than a blank waiting for the keyword.
        if(heading.isEmpty()&&!matches.isEmpty()&&matches.get(0).start>=18){
            String lead=s.substring(0,matches.get(0).start).trim();
            String complete=completeLead(lead);
            if(complete.length()<=65&&complete.codePoints().anyMatch(Character::isLetter))heading=complete;
        }
        heading=completeLead(heading);
        int n=matches.size();
        boolean hasVosk = (sceneWords != null && !sceneWords.isEmpty())
            || (orderedWords != null && !orderedWords.isEmpty());
        // Give each topic its own speech-proportional (or EXACT Vosk-anchored) onset; reserve room for a readable hold.
        long usable=Math.max(1,scroll-first);
        long step=Math.max(1,Math.min(1500,usable/Math.max(1,n)));
        long hold=Math.min(460,Math.max(45,step/3));
        // Do not pull the final keywords forward by an entire animation window.
        long finishReserve=Math.min(240,Math.max(100,step/5));
        long last=Math.max(first,scroll-finishReserve);
        // V1020: Single authoritative semantic reveal scheduler!
        // Resolve every beat monotonically using contiguous clause matching + semantic display words
        // so repeated stopwords ("में", "या", "के", ...) NEVER trigger premature icon reveals.
        List<Sample4WordSyncPlan.ClauseSemanticAnchor> anchors=new ArrayList<>(n);
        int orderedCursor=0;
        int voskBeatCount=0;
        for(int j=0;j<n;j++){
            Match match=matches.get(j);
            long estSpeech=phraseTarget(scene,s,match.start);
            Sample4KeywordSelector.Selection semSel=Sample4KeywordSelector.selectSemantic(
                match.label, s, true, false, null, null);
            List<String> semWords=semSel!=null&&!semSel.words.isEmpty()?semSel.words:Collections.emptyList();
            Sample4WordSyncPlan.ClauseSemanticAnchor anchor=
                Sample4WordSyncPlan.resolveClauseAndSemanticAnchor(
                    match.label, semWords, orderedWords, sceneWords,
                    orderedCursor, estSpeech, scene.start, scene.end);
            anchors.add(anchor);
            if(anchor!=null){
                voskBeatCount++;
                if(anchor.nextCursor>orderedCursor)orderedCursor=anchor.nextCursor;
            }
        }
        boolean anyVoskBeat=voskBeatCount>0;
        long preScrollFrame=Math.max(scene.start,Sample4PagePlan.lastPreScrollFrameMs(scroll));
        long gap=n<=1?0:Math.min(Sample4StyleProfile.MIN_REVEAL_GAP_MS,(last-first)/(n-1));
        List<Long> starts=new ArrayList<>(n);
        for(int j=0;j<n;j++){
            Match match=matches.get(j);
            Sample4WordSyncPlan.ClauseSemanticAnchor anchor=anchors.get(j);
            if(anchor!=null){
                // Quantize verified Vosk semantic cue cleanly to 30 FPS (0..+33ms, NEVER early!).
                // Zero legacy lead subtraction, zero 420ms forced spacing, zero finishReserve pull-back!
                long cueCeiling=preScrollFrame;
                long quantized=Sample4PagePlan.frameAtOrAfter(Math.max(scene.start,Math.min(anchor.cueStartMs,cueCeiling)));
                if(quantized>cueCeiling)quantized=cueCeiling;
                if(j>0&&quantized<starts.get(j-1)+33L){
                    quantized=Math.min(cueCeiling,starts.get(j-1)+33L);
                }
                starts.add(quantized);
            }else{
                long estSpeech=phraseTarget(scene,s,match.start);
                long lead=Math.min(65,Math.max(20,step/9));
                long ideal=estSpeech-(match.icon==null?0:lead);
                long lower=j==0?first:starts.get(j-1)+gap;
                // Do not let an unaligned beat push past a following Vosk-anchored beat.
                long nextVoskCap=Math.min(preScrollFrame,last-(n-1-j)*gap);
                if(anyVoskBeat){
                    for(int k=j+1;k<n;k++){
                        if(anchors.get(k)!=null){
                            nextVoskCap=Math.min(nextVoskCap,Math.max(lower,anchors.get(k).cueStartMs-33L));
                            break;
                        }
                    }
                }
                long ts=Math.min(preScrollFrame,Math.max(lower,Math.min(ideal,Math.max(lower,nextVoskCap))));
                if(j==0&&heading.isEmpty()&&(scene.clock==null||match.start==0)){
                    ts=Math.min(preScrollFrame,first);
                }
                starts.add(ts);
            }
        }
        List<Beat> beats=new ArrayList<>(n);
        for(int j=0;j<n;j++){
            Match match=matches.get(j);
            Sample4WordSyncPlan.ClauseSemanticAnchor anchor=anchors.get(j);
            long ts=Math.min(preScrollFrame,starts.get(j));
            long next=j+1<n?Math.min(preScrollFrame,starts.get(j+1)):scroll;
            long holdMin=anchor!=null?Math.min(180L,Math.max(0L,(next-ts)/5L)):Math.min(hold,Math.max(25L,(next-ts)/4L));
            long available=Math.max(0L,next-ts-holdMin);
            boolean adaptive=match.icon==null&&!Sample4PagePlan.textOnly(s)&&n<=Sample4ArtworkSlots.MAX_SLOTS
                &&match.label.codePoints().anyMatch(Character::isLetter);
            int components=new Beat(match.icon,match.label,match.start,ts,ts,ts,adaptive).componentCount();
            long desired=components==0?0:Math.min(1460,410+components*325L);
            // Adaptive drawing speed: finish drawing on or before the last valid 30 FPS pre-scroll frame!
            long endCeiling=Math.max(ts,preScrollFrame);
            long end=Math.min(endCeiling,ts+Math.min(available,desired));
            long label;
            if(anchor!=null){
                // Icon and Hindi text share the EXACT same authoritative reveal timestamp!
                label=Math.min(ts,Math.min(preScrollFrame,Sample4PagePlan.labelLatest(scroll,ts)));
            }else{
                long target=phraseTarget(scene,s,match.start);
                label=Math.max(ts,Math.min(target,end));
                if(j==0&&heading.isEmpty()&&(scene.clock==null||match.start==0)){
                    label=Math.min(label,ts+Math.min(220,Math.max(0,(next-ts)/3)));
                }
                label=Math.min(preScrollFrame,Math.min(label,Sample4PagePlan.labelLatest(scroll,ts)));
            }
            double endFraction=speechWeight(s.substring(0,match.end))/Math.max(1,speechWeight(s));
            long rawPhraseEnd=anchor!=null?anchor.clauseEndMs:scene.phraseTime(endFraction);
            long phraseCeiling=Math.max(ts,scene.end);
            long phraseEnd=Math.max(Math.min(phraseCeiling,ts+40L),Math.min(phraseCeiling,rawPhraseEnd));
            String beatSrc;
            if(anchor!=null){
                beatSrc=(anchor.matchedCount>=anchor.targetCount)?Sample4WordSyncPlan.MODE_VOSK_EXACT:Sample4WordSyncPlan.MODE_HYBRID;
            }else{
                beatSrc=(scene.clock!=null&&scene.clock.usable())
                    ?Sample4WordSyncPlan.MODE_ACOUSTIC_PAUSE_ASSISTED
                    :Sample4WordSyncPlan.MODE_PHRASE_FALLBACK;
            }
            long syncErr=anchor!=null?Math.abs(label-anchor.cueStartMs):0L;
            double beatConf=anchor!=null?anchor.confidence:0.0;
            beats.add(new Beat(match.icon,match.label,match.start,ts,end,label,adaptive,phraseEnd,
                beatSrc,anchor!=null?anchor.cueStartMs:label,phraseEnd,syncErr,beatConf,
                anchor!=null?anchor.rangeStartIdx:-1,anchor!=null?anchor.rangeEndIdx:-1));
        }
        return new Page(heading,first,beats);
    }
}

