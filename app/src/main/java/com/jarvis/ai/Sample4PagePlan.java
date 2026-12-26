package com.jarvis.ai;

import java.util.*;

/** Geometry and clock for the native, text-safe Sample 4 final infographic. */
final class Sample4PagePlan {
    static final String MODE = "SAMPLE4_NATIVE_SKETCH_V17";
    static boolean isSketchMode(String mode){return MODE.equals(mode)||"SAMPLE4_NATIVE_SKETCH_V16".equals(mode)||"SAMPLE4_NATIVE_SKETCH_V15".equals(mode)||"SAMPLE4_NATIVE_SKETCH_V4".equals(mode)||"SAMPLE4_NATIVE_SKETCH_V5".equals(mode)||"SAMPLE4_NATIVE_SKETCH_V6".equals(mode)||"SAMPLE4_NATIVE_SKETCH_V7".equals(mode)||"SAMPLE4_NATIVE_SKETCH_V8".equals(mode)||"SAMPLE4_NATIVE_SKETCH_V9".equals(mode)||"SAMPLE4_NATIVE_SKETCH_V10".equals(mode)||"SAMPLE4_NATIVE_SKETCH_V11".equals(mode)||"SAMPLE4_NATIVE_SKETCH_V12".equals(mode)||"SAMPLE4_NATIVE_SKETCH_V13".equals(mode)||"SAMPLE4_NATIVE_SKETCH_V14".equals(mode);}
    static boolean isNativeMode(String mode){return isSketchMode(mode)||"SAMPLE4_NATIVE_ARTWORK_V3".equals(mode)||"SAMPLE4_NATIVE_ARTWORK_V2".equals(mode);}
    static final int WIDTH = 1920, HEIGHT = 1080;
    static final int DOT_SPACING = 42;
    static final float TRACE_FRACTION = .55f;
    static final long FADE_MS = 160;
    static final long MAX_BLANK_INTRO_MS = 650;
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

    static final long SHORT_SCENE_THRESHOLD_MS = 900L;

    static boolean isShortScene(LocalFinalEditPlan.Scene scene){
        return scene!=null&&(scene.end-scene.start)<SHORT_SCENE_THRESHOLD_MS;
    }

    static long authoritativeSpeechEnd(LocalFinalEditPlan.Scene scene,
                                       List<Sample4WordAlignmentStore.AlignedWordEntry> orderedWords) {
        if (scene == null || orderedWords == null || orderedWords.isEmpty()) return -1L;
        long maxEnd = -1L;
        for (Sample4WordAlignmentStore.AlignedWordEntry e : orderedWords) {
            if (e != null && e.exactWord) {
                long clamped = Math.max(scene.start, Math.min(e.endMs, scene.end));
                if (clamped > maxEnd) maxEnd = clamped;
            }
        }
        return maxEnd;
    }

    static long authoritativeSpeechEnd(LocalFinalEditPlan.Scene scene, Sample4MotionPlan.Page page) {
        if (scene == null || page == null || page.beats == null || page.beats.isEmpty()) return -1L;
        long maxEnd = -1L;
        for (Sample4MotionPlan.Beat b : page.beats) {
            if (b != null && b.usesVoskTiming()) {
                long candidate = Math.max(b.spokenEndMs, b.phraseEnd);
                long clamped = Math.max(scene.start, Math.min(candidate, scene.end));
                if (clamped > maxEnd) maxEnd = clamped;
            }
        }
        return maxEnd;
    }

    static long transitionMs(LocalFinalEditPlan.Scene scene) {
        return transitionMs(scene, false);
    }
    static long transitionMs(LocalFinalEditPlan.Scene scene, boolean isFinalScene) {
        // V1018: Hold the final scene (e.g., S133) cleanly instead of scrolling off to blank white.
        if (isFinalScene) return 0L;
        long span=scene.end-scene.start;
        // Short-scene intelligent pacing: keep ~67-80% of the scene readable while guaranteeing
        // a real blank frame at 30 FPS (50ms tail for >=250ms scenes). Never cuts or stretches narration.
        if(span<SHORT_SCENE_THRESHOLD_MS){
            // V1019 (S65): prioritize illustration visibility; reduce or minimize scrolling on very short scenes.
            long minTrans=span>=250L?66L:50L;
            long quietShort=scene.clock==null?0L:Math.max(0L,scene.end-scene.speechEnd());
            long cap=span<650L
                ? Math.max(minTrans,Math.min(115L,span/6L))
                : Math.max(minTrans,Math.min(165L,span/5L));
            if(quietShort>=minTrans&&quietShort<cap)cap=quietShort;
            return Math.min(cap,Math.max(34L,span/2L));
        }
        if(scene.clock==null)return Math.min(420,Math.max(100,span/7));
        // Prioritize holding the complete page through the spoken phrase.
        // If there is no usable pause, only a short exit can fit without altering the narration.
        long quiet=Math.max(0,scene.end-scene.speechEnd());
        long desired=Math.max(220,Math.min(620,quiet));
        // When speech runs near the scene seam, cap transition so narration finishes before scroll-off.
        if(quiet>=100&&quiet<desired)desired=quiet;
        return Math.min(desired,Math.max(100,span/4));
    }
    /** Vosk-aware transition length: NEVER begins scrolling before authoritative speech ends. */
    static long transitionMs(LocalFinalEditPlan.Scene scene, boolean isFinalScene, long authoritativeSpeechEndMs) {
        if (isFinalScene) return 0L;
        if (authoritativeSpeechEndMs < 0L) return transitionMs(scene, false);
        long span = scene.end - scene.start;
        long effectiveEnd = Math.max(scene.start, Math.min(scene.end, authoritativeSpeechEndMs));
        long quietAuth = Math.max(0L, scene.end - effectiveEnd);
        if (span < SHORT_SCENE_THRESHOLD_MS) {
            // Prioritize short-scene readability: clean cut (0ms scroll) when span < 650ms or quiet tail < 2 frames.
            if (span < 650L || quietAuth < 66L) return 0L;
            long cap = Math.max(66L, Math.min(165L, span / 5L));
            return Math.min(quietAuth, cap);
        }
        if (quietAuth < 66L) return 0L;
        long desired = Math.min(620L, quietAuth);
        return Math.min(desired, Math.max(66L, span / 4L));
    }
    static long blankTailMs(LocalFinalEditPlan.Scene scene){
        long span=scene.end-scene.start;
        long trans=transitionMs(scene);
        if(span<SHORT_SCENE_THRESHOLD_MS){
            if(span>=250L)return Math.min(50L,Math.max(50L,trans/3L));
            return Math.min(34L,Math.max(17L,trans/2L));
        }
        return Math.min(90,Math.max(50,trans/5));
    }
    static long blankTailMs(LocalFinalEditPlan.Scene scene, long authoritativeSpeechEndMs) {
        if (authoritativeSpeechEndMs < 0L) return blankTailMs(scene);
        long trans = transitionMs(scene, false, authoritativeSpeechEndMs);
        if (trans <= 0L) return 0L;
        long span = scene.end - scene.start;
        if (span < SHORT_SCENE_THRESHOLD_MS) {
            return Math.min(50L, Math.max(17L, trans / 3L));
        }
        return Math.min(90L, Math.max(33L, trans / 5L));
    }
    static long scrollStart(LocalFinalEditPlan.Scene scene) {
        return scene.end-transitionMs(scene, false);
    }
    static long scrollStart(LocalFinalEditPlan.Scene scene, boolean isFinalScene) {
        return scene.end-transitionMs(scene, isFinalScene);
    }
    static long scrollStart(LocalFinalEditPlan.Scene scene, boolean isFinalScene, long authoritativeSpeechEndMs) {
        return scene.end-transitionMs(scene, isFinalScene, authoritativeSpeechEndMs);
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
        long span=scene.end-scene.start;
        long scroll=scrollStart(scene);
        long usable=scroll-scene.start;
        if(span<SHORT_SCENE_THRESHOLD_MS){
            // Show short-scene content promptly (frame 1) so the viewer gets maximum reading time.
            return Math.min(scroll-Math.min(usable,Math.max(40L,usable/2L)),scene.start+Math.min(17L,Math.max(0L,usable/6L)));
        }
        long intro=scene.start+Math.min(115,Math.max(20,span/12));
        // Even when the measured speech begins near its scene cut, retain
        // enough time for a visible page and at least one complete video frame.
        long reserve=Math.min(440,Math.max(100,usable/3));
        long speechStart=scene.speechStart();
        // Avoid unnecessarily long blank-screen intros when a scene begins with extended silence.
        if(speechStart>scene.start+MAX_BLANK_INTRO_MS)speechStart=scene.start+MAX_BLANK_INTRO_MS;
        return Math.max(intro,Math.min(scroll-reserve,Math.max(intro,speechStart)));
    }
    static final int FPS = 30;

    /** Exact encoded millisecond timestamp for 30 FPS frame index `frameIndex` (matches Media3/Surface clock). */
    static long frameMs(long frameIndex) {
        if (frameIndex <= 0L) return 0L;
        return (frameIndex * 1000L) / FPS;
    }

    static long frameIndexAtOrBefore(long ms) {
        if (ms < 0L) return -1L;
        return ((ms + 1L) * FPS - 1L) / 1000L;
    }

    static long frameIndexAtOrAfter(long ms) {
        if (ms <= 0L) return 0L;
        return (ms * FPS + 999L) / 1000L;
    }

    /** Last valid 30 FPS encoded frame strictly before `scrollMs`. */
    static long lastPreScrollFrameMs(long scrollMs) {
        long idx = frameIndexAtOrBefore(scrollMs - 1L);
        return idx <= 0L ? 0L : frameMs(idx);
    }

    /** Shared by renderer and verifier. Never pushes fade completion past the last pre-scroll 30 FPS frame. */
    static long labelFadeMs(long scroll, long at) {
        long late = lastPreScrollFrameMs(scroll);
        if (at >= late) return 0L;
        long raw = Math.min(230L, (scroll - at - 40L) / 2L);
        return Math.max(0L, Math.min(raw, late - at));
    }

    static long labelLatest(long scroll, long start) {
        return Math.max(start, scroll - 75L);
    }

    /** The actual 30fps native image clock uses floor(frame * 1000 / 30).
     * Sample a frame in the visible interval, never during the intentional fade. */
    static long frameAtOrBefore(long ms) {
        long idx = frameIndexAtOrBefore(ms);
        return idx < 0L ? -1L : frameMs(idx);
    }

    static long frameAtOrAfter(long ms) {
        return frameMs(frameIndexAtOrAfter(ms));
    }

    static long firstSettledText(LocalFinalEditPlan.Scene scene, Sample4MotionPlan.Page page, Sample4SourceTimeline source) {
        return firstSettledText(scene, page, source, false, -1L);
    }

    static long firstSettledText(LocalFinalEditPlan.Scene scene, Sample4MotionPlan.Page page, Sample4SourceTimeline source, boolean isFinalScene) {
        return firstSettledText(scene, page, source, isFinalScene, -1L);
    }

    /**
     * Single source of truth for a beat's effective label reveal timestamp (ms),
     * shared identically by Sample4ArtworkOverlay, Sample4PreflightScheduler,
     * Sample4PagePlan, and Sample4EncodedVisualVerifier.
     *
     * Matches renderer precedence: authoritative Vosk beat timing always wins
     * over estimated source-artwork label timings.
     */
    static long effectiveLabelAt(Sample4MotionPlan.Beat beat, Sample4SourceTimeline source, int beatIndex) {
        if (beat == null) return 0L;
        if (beat.usesVoskTiming()) return beat.labelAt;
        if (source != null && source.labelAt != null && beatIndex >= 0 && beatIndex < source.labelAt.length) {
            return source.labelAt[beatIndex];
        }
        return beat.labelAt;
    }

    /**
     * Computes the earliest timestamp (ms) at which ANY rendered visual element
     * (unsuppressed heading, illustration reveal, or label) can appear in a scene.
     */
    static long firstVisualOnsetMs(LocalFinalEditPlan.Scene scene, Sample4MotionPlan.Page page,
                                   Sample4SourceTimeline source, long scrollMs,
                                   boolean headingSuppressed, long[] persistedSourceRevealStarts,
                                   long[] persistedSourceLabelAt) {
        long effectiveScroll = Math.max(scene.start + 1L, Math.min(scene.end, scrollMs));
        long raw = Long.MAX_VALUE;
        if (page != null && page.heading != null && !page.heading.isEmpty() && !headingSuppressed) {
            Sample4KeywordSelector.Selection hSel = Sample4KeywordSelector.selectHeading(page.heading, false);
            if (!hSel.suppressed && !hSel.words.isEmpty()) {
                raw = Math.min(raw, page.headingAt);
            }
        }
        if (page != null) {
            for (int i = 0; i < page.beats.size(); i++) {
                Sample4MotionPlan.Beat b = page.beats.get(i);
                long lblAt;
                if (b.usesVoskTiming()) {
                    lblAt = b.labelAt;
                } else if (source != null && source.labelAt != null && i < source.labelAt.length) {
                    lblAt = source.labelAt[i];
                } else if (persistedSourceLabelAt != null && i < persistedSourceLabelAt.length) {
                    lblAt = persistedSourceLabelAt[i];
                } else {
                    lblAt = b.labelAt;
                }
                raw = Math.min(raw, lblAt);
                if (source == null && (persistedSourceRevealStarts == null || persistedSourceRevealStarts.length == 0)) {
                    raw = Math.min(raw, b.start);
                }
            }
        }
        if (source != null && source.reveals != null) {
            for (Sample4SourceTimeline.Reveal r : source.reveals) {
                if (r != null) raw = Math.min(raw, r.start);
            }
        } else if (persistedSourceRevealStarts != null) {
            for (long s : persistedSourceRevealStarts) {
                if (s < Long.MAX_VALUE) raw = Math.min(raw, s);
            }
        }
        if (raw == Long.MAX_VALUE) return Math.min(scene.start, lastPreScrollFrameMs(effectiveScroll));
        return Math.max(scene.start, Math.min(raw, lastPreScrollFrameMs(effectiveScroll)));
    }

    static long firstSettledText(LocalFinalEditPlan.Scene scene, Sample4MotionPlan.Page page, Sample4SourceTimeline source,
                                 boolean isFinalScene, long authoritativeSpeechEndMs) {
        long scroll = scrollStart(scene, isFinalScene, authoritativeSpeechEndMs);
        long first = Long.MAX_VALUE;
        if (!page.heading.isEmpty()) first = page.headingAt + labelFadeMs(scroll, page.headingAt);
        for (int i = 0; i < page.beats.size(); i++) {
            long at = effectiveLabelAt(page.beats.get(i), source, i);
            first = Math.min(first, at + labelFadeMs(scroll, at));
        }
        return first;
    }

    static long lastSettledContent(LocalFinalEditPlan.Scene scene, Sample4MotionPlan.Page page, Sample4SourceTimeline source) {
        return lastSettledContent(scene, page, source, false, -1L);
    }

    static long lastSettledContent(LocalFinalEditPlan.Scene scene, Sample4MotionPlan.Page page, Sample4SourceTimeline source, boolean isFinalScene) {
        return lastSettledContent(scene, page, source, isFinalScene, -1L);
    }

    static long lastSettledContent(LocalFinalEditPlan.Scene scene, Sample4MotionPlan.Page page, Sample4SourceTimeline source,
                                   boolean isFinalScene, long authoritativeSpeechEndMs) {
        long scroll = scrollStart(scene, isFinalScene, authoritativeSpeechEndMs);
        long last = scene.start;
        if (!page.heading.isEmpty()) last = Math.max(last, page.headingAt + labelFadeMs(scroll, page.headingAt));
        for (int i = 0; i < page.beats.size(); i++) {
            Sample4MotionPlan.Beat b = page.beats.get(i);
            long at = effectiveLabelAt(b, source, i);
            last = Math.max(last, at + labelFadeMs(scroll, at));
            if (source == null) last = Math.max(last, b.fillEnd);
        }
        if (source != null) {
            for (Sample4SourceTimeline.Reveal reveal : source.reveals) {
                if (reveal != null) last = Math.max(last, reveal.end);
            }
        }
        return last;
    }

    /** Early, middle, and final checkpoints calculated from fully opaque label
     * timing and completed artwork, including scenes shorter than 400ms. */
    static List<Long> visibleCheckTimes(LocalFinalEditPlan.Scene scene, Sample4MotionPlan.Page page, Sample4SourceTimeline source) {
        return visibleCheckTimes(scene, page, source, false, -1L);
    }

    static List<Long> visibleCheckTimes(LocalFinalEditPlan.Scene scene, Sample4MotionPlan.Page page, Sample4SourceTimeline source, boolean isFinalScene) {
        return visibleCheckTimes(scene, page, source, isFinalScene, -1L);
    }

    static List<Long> visibleCheckTimes(LocalFinalEditPlan.Scene scene, Sample4MotionPlan.Page page, Sample4SourceTimeline source,
                                        boolean isFinalScene, long authoritativeSpeechEndMs) {
        long scroll = scrollStart(scene, isFinalScene, authoritativeSpeechEndMs);
        return visibleCheckTimesForScroll(scene, page, source, scroll);
    }

    /** Explicit-scroll overload shared by preflight recovery, renderer checks, and post-encode verification. */
    static List<Long> visibleCheckTimesForScroll(LocalFinalEditPlan.Scene scene, Sample4MotionPlan.Page page,
                                                 Sample4SourceTimeline source, long scrollMs) {
        return visibleCheckTimesForScroll(scene, page, source, scrollMs, false, null);
    }

    /** Explicit-scroll overload aware of heading suppression and persisted source label timings. */
    static List<Long> visibleCheckTimesForScroll(LocalFinalEditPlan.Scene scene, Sample4MotionPlan.Page page,
                                                 Sample4SourceTimeline source, long scrollMs,
                                                 boolean headingSuppressed, long[] persistedSourceLabelAt) {
        long effectiveScroll = Math.max(scene.start + 1L, Math.min(scene.end, scrollMs));
        long rawFirst = Long.MAX_VALUE;
        if (!page.heading.isEmpty() && !headingSuppressed) {
            Sample4KeywordSelector.Selection hSel = Sample4KeywordSelector.selectHeading(page.heading, false);
            if (!hSel.suppressed && !hSel.words.isEmpty()) {
                rawFirst = page.headingAt + labelFadeMs(effectiveScroll, page.headingAt);
            }
        }
        for (int i = 0; i < page.beats.size(); i++) {
            Sample4MotionPlan.Beat b = page.beats.get(i);
            long at;
            if (b.usesVoskTiming()) {
                at = b.labelAt;
            } else if (source != null && source.labelAt != null && i < source.labelAt.length) {
                at = source.labelAt[i];
            } else if (persistedSourceLabelAt != null && i < persistedSourceLabelAt.length) {
                at = persistedSourceLabelAt[i];
            } else {
                at = b.labelAt;
            }
            rawFirst = Math.min(rawFirst, at + labelFadeMs(effectiveScroll, at));
        }
        long rawSettled = scene.start;
        if (!page.heading.isEmpty() && !headingSuppressed) {
            rawSettled = Math.max(rawSettled, page.headingAt + labelFadeMs(effectiveScroll, page.headingAt));
        }
        for (int i = 0; i < page.beats.size(); i++) {
            Sample4MotionPlan.Beat b = page.beats.get(i);
            long at;
            if (b.usesVoskTiming()) {
                at = b.labelAt;
            } else if (source != null && source.labelAt != null && i < source.labelAt.length) {
                at = source.labelAt[i];
            } else if (persistedSourceLabelAt != null && i < persistedSourceLabelAt.length) {
                at = persistedSourceLabelAt[i];
            } else {
                at = b.labelAt;
            }
            rawSettled = Math.max(rawSettled, at + labelFadeMs(effectiveScroll, at));
            if (source == null) rawSettled = Math.max(rawSettled, b.fillEnd);
        }
        if (source != null) {
            for (Sample4SourceTimeline.Reveal reveal : source.reveals) {
                if (reveal != null) rawSettled = Math.max(rawSettled, reveal.end);
            }
        }
        long first = rawFirst == Long.MAX_VALUE ? frameAtOrAfter(scene.start) : frameAtOrAfter(rawFirst);
        long late = frameAtOrBefore(effectiveScroll - 1L);
        if (first > late || rawSettled > late) {
            throw new IllegalArgumentException("No settled pre-scroll frame at Scene " + scene.number
                + " (first=" + first + ", settled=" + rawSettled + ", scroll=" + effectiveScroll + ")");
        }
        long desiredEarly = scene.start + Math.min(700L, Math.max(180L, (scene.end - scene.start) / 4L));
        long early = Math.min(late, Math.max(first, frameAtOrAfter(desiredEarly)));
        long middle = Math.min(late, Math.max(first, frameAtOrAfter(scene.start + (scene.end - scene.start) / 2L)));
        return new ArrayList<>(new TreeSet<>(Arrays.asList(early, middle, late)));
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
    /** Smooth natural deceleration with zero overshoot or bounce. */
    static float easeOutCubic(float t) {
        t=Math.max(0f,Math.min(1f,t));
        float inv=1f-t;
        return 1f-inv*inv*inv;
    }
    // Subtle, disciplined local entrance motion (7% settle, zero zoom-shake or bounce).
    static float popScale(float q){
        return .93f+.07f*easeOutCubic(q/.68f);
    }
    // Crisp fast onset (V1019): navy sketch reaches full opacity by 12% progress with zero faded intro.
    static float popOpacity(float q){
        if(q<=0f)return 0f;
        return Math.min(1f, 0.55f + 0.45f * ease(q/.12f));
    }
    static float popFill(float q){return ease((q-TRACE_FRACTION)/(1-TRACE_FRACTION));}
    static float scroll(LocalFinalEditPlan.Scene scene,long timeMs) {
        return scroll(scene, false, timeMs, -1L);
    }
    /** Final-scene-aware scroll curve: holds S133 cleanly at 0f instead of scrolling off to blank white. */
    static float scroll(LocalFinalEditPlan.Scene scene,boolean isFinalScene,long timeMs) {
        return scroll(scene, isFinalScene, timeMs, -1L);
    }
    /** Vosk-aware scroll curve: never removes illustrations/text before authoritative speech finishes. */
    static float scroll(LocalFinalEditPlan.Scene scene,boolean isFinalScene,long timeMs,long authoritativeSpeechEndMs) {
        if (isFinalScene) return 0f;
        long trans = transitionMs(scene, false, authoritativeSpeechEndMs);
        if (trans <= 0L) return 0f;
        long start = scene.end - trans;
        if (timeMs < start) return 0f;
        return ease((timeMs - start) / (float) Math.max(1L, trans - blankTailMs(scene, authoritativeSpeechEndMs)));
    }
    /** Whole-page scroll-off displacement {dx, dy} so the entire composition moves together. */
    static float[] scrollOffset(LocalFinalEditPlan.Scene scene,int totalScenes,long timeMs){
        return scrollOffset(scene,scene.number-1,totalScenes,timeMs,-1L);
    }
    /** Position-aware overload so non-consecutive previews (e.g., S1, S30, S65, S100, S133) alternate LEFT/UP properly and hold the final scene. */
    static float[] scrollOffset(LocalFinalEditPlan.Scene scene,int sceneIndex,int totalScenes,long timeMs){
        return scrollOffset(scene,sceneIndex,totalScenes,timeMs,-1L);
    }
    static float[] scrollOffset(LocalFinalEditPlan.Scene scene,int sceneIndex,int totalScenes,long timeMs,long authoritativeSpeechEndMs){
        boolean isFinal = totalScenes > 0 && sceneIndex >= totalScenes - 1;
        float p=scroll(scene,isFinal,timeMs,authoritativeSpeechEndMs);
        if(p<=0f)return new float[]{0f,0f};
        Sample4StyleProfile.TransitionType dir=Sample4StyleProfile.transitionForSceneIndex(sceneIndex,Math.max(1,totalScenes));
        if(dir==Sample4StyleProfile.TransitionType.WHOLE_PAGE_SCROLL_UP){
            return new float[]{0f,-HEIGHT*p};
        }
        return new float[]{-WIDTH*p,0f};
    }

    /** Scroll curve using an explicit preflight-resolved scroll start (CLEAN_CUT when scrollStartMs >= scene.end). */
    static float scrollForStart(LocalFinalEditPlan.Scene scene, boolean isFinalScene, long scrollStartMs, long timeMs) {
        if (isFinalScene || scrollStartMs >= scene.end || timeMs < scrollStartMs) return 0f;
        long trans = Math.max(1L, scene.end - scrollStartMs);
        long tail = (scene.end - scene.start) < SHORT_SCENE_THRESHOLD_MS
            ? Math.min(50L, Math.max(0L, trans / 3L))
            : Math.min(90L, Math.max(0L, trans / 5L));
        return ease((timeMs - scrollStartMs) / (float) Math.max(1L, trans - tail));
    }

    static float[] scrollOffsetForStart(LocalFinalEditPlan.Scene scene, int sceneIndex, int totalScenes, long scrollStartMs, long timeMs) {
        boolean isFinal = totalScenes > 0 && sceneIndex >= totalScenes - 1;
        float p = scrollForStart(scene, isFinal, scrollStartMs, timeMs);
        if (p <= 0f) return new float[]{0f, 0f};
        Sample4StyleProfile.TransitionType dir = Sample4StyleProfile.transitionForSceneIndex(sceneIndex, Math.max(1, totalScenes));
        if (dir == Sample4StyleProfile.TransitionType.WHOLE_PAGE_SCROLL_UP) {
            return new float[]{0f, -HEIGHT * p};
        }
        return new float[]{-WIDTH * p, 0f};
    }
}


