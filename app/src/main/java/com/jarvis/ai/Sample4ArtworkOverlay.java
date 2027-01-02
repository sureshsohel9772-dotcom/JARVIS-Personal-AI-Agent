package com.jarvis.ai;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PathMeasure;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.text.TextPaint;
import androidx.media3.common.VideoFrameProcessingException;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.effect.BitmapOverlay;
import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Approved Sample 4 layout upgraded with Sample 3D Poppins Bold (700) Devanagari typography:
 * - Authentic bundled Poppins Bold font (zero network dependency).
 * - Colors: Navy Blue #15365B (primary) -> Cyan Blue #008EAF (highlight after spoken word finishes) on pure white #FFFFFF.
 * - Zero unnecessary text boxes, ribbons, shadows, gradients, or decorative effects.
 * - Smart semantic Hindi keyword selection (2–5 words max; exact numbers preserved; no full sentences).
 * - Whole-word Unicode-shaped left-to-right scroll-in animation synchronized to voice-over timing.
 * - Suppresses duplicate native labels on scenes with confirmed embedded artwork text.
 */
@UnstableApi
final class Sample4ArtworkOverlay extends BitmapOverlay {
    private static final int W = Sample4PagePlan.WIDTH, H = Sample4PagePlan.HEIGHT;
    private static final int BG = Sample4Typography.COLOR_CANVAS_WHITE;
    private static final int NAVY = Sample4Typography.COLOR_PRIMARY_NAVY;
    private static final int CYAN = Sample4Typography.COLOR_HIGHLIGHT_CYAN;
    private static final int QUALIFIER = Sample4Typography.COLOR_QUALIFIER;

    private final LocalFinalEditPlan plan;
    private final long timeOffsetUs;
    private final List<File> sources;
    private final Set<Integer> adaptiveScenes;
    private final Map<Integer, Sample4SourceTimeline> timelines;
    private final Map<Integer, String> ocrWarnings;
    private final Map<Integer, Sample4EmbeddedTextHandler.HandlingResult> embeddedResults;
    private final Map<Integer, Map<String, Sample4WordSyncPlan.AlignedSpan>> wordAlignments;
    private final Map<Integer, List<Sample4WordAlignmentStore.AlignedWordEntry>> orderedWordAlignments;
    private final Map<Integer, Long> resolvedScrollStarts;
    private final boolean deterministicFallback;
    private final Typeface poppinsBold;
    private Sample4SourceTimeline sourceTimeline;
    private float artLeft, artTop, artScale;
    private float[] sourceLabelCenters, sourceLabelWidths, sourceLabelTops, sourceLabelScales;
    private Sample4AdaptiveArtwork.PageArtwork sourcePage;
    private final List<Sample4NativeSketch> supplements = new ArrayList<>();
    private final List<Sample4MotionPlan.Page> pages = new ArrayList<>();
    private final List<String> scripts;
    private final Bitmap frame = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888);
    private final Bitmap backdrop = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888);
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final List<Sample4NativeSketch> sketches = new ArrayList<>();

    private final List<WordBlock> labelBlocks = new ArrayList<>();
    private final List<WordBlock> prefixBlocks = new ArrayList<>();
    private final List<Sample4WordSyncPlan> wordPlans = new ArrayList<>();
    private WordBlock headingBlock;
    private Sample4WordSyncPlan headingSync;
    // Recomputed on each scene load, including seeks and checkpointed part boundaries.
    private int introSourceIndex = -1;
    private int introSketchIndex = -1;
    private long introSceneStart;
    private long introScrollStart;
    private int loaded = -1;
    private long peakBitmapBytes = 0L;
    private final Map<Integer, SceneTrace> renderedTraces = new java.util.TreeMap<>();

    /** Bounded per-scene record of timestamps ACTUALLY rendered by getBitmap(timeUs). */
    static final class SceneTrace {
        final int sceneNumber;
        final long[] iconFirstVisibleMs;
        final long[] iconLastVisibleMs;
        final long[] textFirstVisibleMs;
        // Decorative lead-in is separate from the narration-scheduled semantic reveal.
        long introArtworkFirstVisibleMs = -1L;
        long transitionStartMs = -1L;
        long transitionEndMs = -1L;
        long lastRenderedMs = -1L;
        long settledFrameStartMs = -1L;
        int framesRendered = 0;

        SceneTrace(int sceneNumber, int beatCount) {
            this.sceneNumber = sceneNumber;
            this.iconFirstVisibleMs = new long[beatCount];
            this.iconLastVisibleMs = new long[beatCount];
            this.textFirstVisibleMs = new long[beatCount];
            java.util.Arrays.fill(this.iconFirstVisibleMs, -1L);
            java.util.Arrays.fill(this.iconLastVisibleMs, -1L);
            java.util.Arrays.fill(this.textFirstVisibleMs, -1L);
        }

        void recordIntroArtwork(long ms) {
            if (introArtworkFirstVisibleMs < 0L || ms < introArtworkFirstVisibleMs)
                introArtworkFirstVisibleMs = ms;
        }

        void recordIcon(int beatIdx, long ms) {
            if (beatIdx < 0 || beatIdx >= iconFirstVisibleMs.length) return;
            if (iconFirstVisibleMs[beatIdx] < 0L || ms < iconFirstVisibleMs[beatIdx]) {
                iconFirstVisibleMs[beatIdx] = ms;
            }
            if (ms > iconLastVisibleMs[beatIdx]) {
                iconLastVisibleMs[beatIdx] = ms;
            }
        }

        void recordText(int beatIdx, long ms) {
            if (beatIdx < 0 || beatIdx >= textFirstVisibleMs.length) return;
            if (textFirstVisibleMs[beatIdx] < 0L || ms < textFirstVisibleMs[beatIdx]) {
                textFirstVisibleMs[beatIdx] = ms;
            }
        }

        long iconVisibilityMs(int beatIdx) {
            if (beatIdx < 0 || beatIdx >= iconFirstVisibleMs.length) return 0L;
            if (iconFirstVisibleMs[beatIdx] < 0L || iconLastVisibleMs[beatIdx] < 0L) return 0L;
            return Math.max(0L, iconLastVisibleMs[beatIdx] - iconFirstVisibleMs[beatIdx]);
        }
    }

    Map<Integer, SceneTrace> getRenderedTraces() {
        return Collections.unmodifiableMap(renderedTraces);
    }

    private SceneTrace traceFor(LocalFinalEditPlan.Scene scene, int beatCount) {
        SceneTrace tr = renderedTraces.get(scene.number);
        if (tr == null) {
            tr = new SceneTrace(scene.number, beatCount);
            renderedTraces.put(scene.number, tr);
        }
        return tr;
    }

    long getPeakBitmapBytes() {
        return peakBitmapBytes;
    }

    private void recordBitmapFootprint() {
        long bytes = (long) W * H * 4L * 2L; // frame + backdrop
        if (sourcePage != null && sourcePage.illustrations != null) {
            for (Sample4AdaptiveArtwork.Illustration ill : sourcePage.illustrations) {
                if (ill != null && ill.filled != null && !ill.filled.isRecycled()) {
                    bytes += (long) ill.filled.getByteCount();
                }
                if (ill != null && ill.outline != null && !ill.outline.isRecycled()) {
                    bytes += (long) ill.outline.getByteCount();
                }
            }
        }
        if (bytes > peakBitmapBytes) peakBitmapBytes = bytes;
    }

    /** Measured layout for complete Unicode-shaped Hindi words arranged cleanly inside a column. */
    private static final class WordLayout {
        final String word;
        final float x;      // Left edge relative to block origin
        final float baselineY;
        final float width;
        final float top;
        final float bottom;

        WordLayout(String word, float x, float baselineY, float width, float top, float bottom) {
            this.word = word;
            this.x = x;
            this.baselineY = baselineY;
            this.width = width;
            this.top = top;
            this.bottom = bottom;
        }
    }

    private static final class WordBlock {
        final List<WordLayout> items;
        final float width;
        final float height;
        final float textSize;

        WordBlock(List<WordLayout> items, float width, float height, float textSize) {
            this.items = items;
            this.width = width;
            this.height = height;
            this.textSize = textSize;
        }

        boolean isEmpty() {
            return items.isEmpty();
        }
    }

    Sample4ArtworkOverlay(LocalFinalEditPlan p, List<File> images, List<String> scripts, Set<Integer> approved) {
        this(null, p, images, scripts, approved, Collections.emptyMap(), Collections.emptyMap(), 0L);
    }

    Sample4ArtworkOverlay(LocalFinalEditPlan p, List<File> images, List<String> scripts, Set<Integer> approved,
                          Map<Integer, Sample4SourceTimeline> clocks) {
        this(null, p, images, scripts, approved, clocks, Collections.emptyMap(), 0L);
    }

    Sample4ArtworkOverlay(LocalFinalEditPlan p, List<File> images, List<String> scripts, Set<Integer> approved,
                          Map<Integer, Sample4SourceTimeline> clocks, long offsetMs) {
        this(null, p, images, scripts, approved, clocks, Collections.emptyMap(), offsetMs);
    }

    /** Full Sample 3D constructor with bundled Poppins Bold context and embedded-text OCR map. */
    Sample4ArtworkOverlay(Context context, LocalFinalEditPlan p, List<File> images, List<String> scripts,
                          Set<Integer> approved, Map<Integer, Sample4SourceTimeline> clocks,
                          Map<Integer, String> ocrWarnings, long offsetMs) {
        this(context, p, images, scripts, approved, clocks, ocrWarnings, Collections.emptyMap(), offsetMs);
    }

    /** Version 1012 Sample 3D constructor with embedded-text region handling results. */
    Sample4ArtworkOverlay(Context context, LocalFinalEditPlan p, List<File> images, List<String> scripts,
                          Set<Integer> approved, Map<Integer, Sample4SourceTimeline> clocks,
                          Map<Integer, String> ocrWarnings,
                          Map<Integer, Sample4EmbeddedTextHandler.HandlingResult> embeddedResults, long offsetMs) {
        this(context, p, images, scripts, approved, clocks, ocrWarnings, embeddedResults, Collections.emptyMap(), offsetMs);
    }

    /** Version 1015 Sample 3D constructor supporting optional genuine forced-aligned Hindi word timestamps. */
    Sample4ArtworkOverlay(Context context, LocalFinalEditPlan p, List<File> images, List<String> scripts,
                          Set<Integer> approved, Map<Integer, Sample4SourceTimeline> clocks,
                          Map<Integer, String> ocrWarnings,
                          Map<Integer, Sample4EmbeddedTextHandler.HandlingResult> embeddedResults,
                          Map<Integer, Map<String, Sample4WordSyncPlan.AlignedSpan>> wordAlignments, long offsetMs) {
        this(context, p, images, scripts, approved, clocks, ocrWarnings, embeddedResults, wordAlignments, Collections.emptyMap(), offsetMs);
    }

    /** Version 1018 Sample 3D constructor consuming ordered Vosk word entries for exact repeated-word & phrase sync. */
    Sample4ArtworkOverlay(Context context, LocalFinalEditPlan p, List<File> images, List<String> scripts,
                          Set<Integer> approved, Map<Integer, Sample4SourceTimeline> clocks,
                          Map<Integer, String> ocrWarnings,
                          Map<Integer, Sample4EmbeddedTextHandler.HandlingResult> embeddedResults,
                          Map<Integer, Map<String, Sample4WordSyncPlan.AlignedSpan>> wordAlignments,
                          Map<Integer, List<Sample4WordAlignmentStore.AlignedWordEntry>> orderedWordAlignments,
                          long offsetMs) {
        this(context, p, images, scripts, approved, clocks, ocrWarnings, embeddedResults,
            wordAlignments, orderedWordAlignments, Collections.emptyMap(), Collections.emptyMap(), offsetMs);
    }

    /** Version 1021 constructor consuming exact preflight-resolved pages and scroll-start timestamps. */
    Sample4ArtworkOverlay(Context context, LocalFinalEditPlan p, List<File> images, List<String> scripts,
                          Set<Integer> approved, Map<Integer, Sample4SourceTimeline> clocks,
                          Map<Integer, String> ocrWarnings,
                          Map<Integer, Sample4EmbeddedTextHandler.HandlingResult> embeddedResults,
                          Map<Integer, Map<String, Sample4WordSyncPlan.AlignedSpan>> wordAlignments,
                          Map<Integer, List<Sample4WordAlignmentStore.AlignedWordEntry>> orderedWordAlignments,
                          Map<Integer, Sample4MotionPlan.Page> resolvedPages,
                          Map<Integer, Long> resolvedScrollStarts,
                          long offsetMs) {
        this(context, p, images, scripts, approved, clocks, ocrWarnings, embeddedResults,
            wordAlignments, orderedWordAlignments, resolvedPages, resolvedScrollStarts, offsetMs, false);
    }

    /** Version 1022 constructor adding deterministicFallback flag for bounded single-part recovery retries. */
    Sample4ArtworkOverlay(Context context, LocalFinalEditPlan p, List<File> images, List<String> scripts,
                          Set<Integer> approved, Map<Integer, Sample4SourceTimeline> clocks,
                          Map<Integer, String> ocrWarnings,
                          Map<Integer, Sample4EmbeddedTextHandler.HandlingResult> embeddedResults,
                          Map<Integer, Map<String, Sample4WordSyncPlan.AlignedSpan>> wordAlignments,
                          Map<Integer, List<Sample4WordAlignmentStore.AlignedWordEntry>> orderedWordAlignments,
                          Map<Integer, Sample4MotionPlan.Page> resolvedPages,
                          Map<Integer, Long> resolvedScrollStarts,
                          long offsetMs,
                          boolean deterministicFallback) {
        this.plan = p;
        this.sources = images;
        this.scripts = scripts;
        this.adaptiveScenes = approved;
        this.timelines = clocks != null ? clocks : Collections.emptyMap();
        this.ocrWarnings = ocrWarnings != null ? ocrWarnings : Collections.emptyMap();
        this.embeddedResults = embeddedResults != null ? embeddedResults : Collections.emptyMap();
        this.wordAlignments = wordAlignments != null ? wordAlignments : Collections.emptyMap();
        this.orderedWordAlignments = orderedWordAlignments != null ? orderedWordAlignments : Collections.emptyMap();
        this.resolvedScrollStarts = resolvedScrollStarts != null ? resolvedScrollStarts : Collections.emptyMap();
        this.deterministicFallback = deterministicFallback;
        this.timeOffsetUs = offsetMs * 1000L;
        this.poppinsBold = Sample4Typography.loadPoppinsBold(context);
        int totalScenes = scripts.size();
        for (int i = 0; i < totalScenes; i++) {
            LocalFinalEditPlan.Scene sc = p.scenes.get(i);
            boolean isFinal = i == totalScenes - 1;
            Sample4MotionPlan.Page preResolved = resolvedPages != null ? resolvedPages.get(sc.number) : null;
            pages.add(preResolved != null ? preResolved : Sample4MotionPlan.create(sc, scripts.get(i),
                this.wordAlignments.get(sc.number), this.orderedWordAlignments.get(sc.number), isFinal));
        }
        Canvas bg = new Canvas(backdrop);
        bg.drawColor(BG);
    }

    private long resolvedScrollFor(LocalFinalEditPlan.Scene scene, Sample4MotionPlan.Page page, boolean isFinalScene) {
        Long override = resolvedScrollStarts.get(scene.number);
        if (override != null) return override;
        long authEnd = Sample4PagePlan.authoritativeSpeechEnd(scene, page);
        return Sample4PagePlan.scrollStart(scene, isFinalScene, authEnd);
    }

    private TextPaint makePaint(float sizePx, int color) {
        TextPaint tp = new TextPaint(Paint.ANTI_ALIAS_FLAG | Paint.SUBPIXEL_TEXT_FLAG);
        tp.setTypeface(poppinsBold);
        tp.setTextLocale(Sample4Typography.HINDI_LOCALE);
        tp.setTextSize(sizePx);
        tp.setColor(color);
        return tp;
    }

    /** Measures complete Unicode-shaped words into balanced centered lines without clipping or overlap. */
    private WordBlock layoutWords(List<String> words, int maxWidth, int desiredSize, int maxHeight, boolean oneLinePreferred) {
        if (words == null || words.isEmpty()) {
            return new WordBlock(Collections.emptyList(), 0f, 0f, desiredSize);
        }
        int safeWidth = Math.max(60, maxWidth);
        WordBlock best = null;
        int minSize = Sample4Typography.MIN_READABLE_FONT_PX;
        for (int size = desiredSize; size >= minSize; size -= 2) {
            TextPaint tp = makePaint(size, NAVY);
            Paint.FontMetrics fm = tp.getFontMetrics();
            float lineHeight = (fm.descent - fm.ascent) * 1.18f;
            float spaceW = Math.max(size * 0.28f, tp.measureText(" "));

            List<List<String>> lines = new ArrayList<>();
            List<Float> lineWidths = new ArrayList<>();
            List<String> current = new ArrayList<>();
            float curW = 0f;
            boolean wordTooWide = false;

            for (String w : words) {
                float ww = tp.measureText(w);
                if (ww > safeWidth) wordTooWide = true;
                float addW = current.isEmpty() ? ww : spaceW + ww;
                if (!current.isEmpty() && curW + addW > safeWidth) {
                    lines.add(current);
                    lineWidths.add(curW);
                    current = new ArrayList<>();
                    current.add(w);
                    curW = ww;
                } else {
                    current.add(w);
                    curW += addW;
                }
            }
            if (!current.isEmpty()) {
                lines.add(current);
                lineWidths.add(curW);
            }

            float totalH = lines.size() * lineHeight;
            List<WordLayout> positioned = new ArrayList<>(words.size());
            float maxLineW = 0f;
            for (int r = 0; r < lines.size(); r++) {
                float lw = lineWidths.get(r);
                maxLineW = Math.max(maxLineW, lw);
                float x = (safeWidth - lw) / 2f;
                float top = r * lineHeight;
                float baseline = top - fm.ascent + (lineHeight - (fm.descent - fm.ascent)) / 2f;
                float bottom = top + lineHeight;
                for (String w : lines.get(r)) {
                    float ww = tp.measureText(w);
                    positioned.add(new WordLayout(w, x, baseline, ww, top, bottom));
                    x += ww + spaceW;
                }
            }
            best = new WordBlock(positioned, safeWidth, totalH, size);
            boolean fitsLine = !oneLinePreferred || lines.size() == 1 || size <= 42;
            if (!wordTooWide && totalH <= maxHeight && fitsLine) {
                return best;
            }
        }
        return best;
    }

    private float bodyTop() {
        return (headingBlock == null || headingBlock.isEmpty())
            ? Sample4Typography.SAFE_MARGIN_TOP
            : Math.max(166f, Sample4Typography.SAFE_MARGIN_TOP + 8f + headingBlock.height + 34f);
    }

    private void clearSourceArt() {
        if (sourcePage != null) sourcePage.recycle();
        sourcePage = null;
        sourceTimeline = null;
        supplements.clear();
    }

    private float aspect(int i) {
        Sample4NativeSketch sketch = sketches.get(i);
        return sketch != null ? sketch.aspect() : 0f;
    }

    private boolean sceneHasEmbeddedText(int sceneNumber) {
        Sample4EmbeddedTextHandler.HandlingResult hr = embeddedResults.get(sceneNumber);
        if (hr != null) {
            return hr.suppressDuplicateNativeLabel;
        }
        return Sample4RecoveryPlan.hasConfirmedEmbeddedText(ocrWarnings.get(sceneNumber));
    }

    private void load(int index) {
        loaded = index;
        sketches.clear();
        labelBlocks.clear();
        prefixBlocks.clear();
        wordPlans.clear();
        clearSourceArt();

        Sample4MotionPlan.Page page = pages.get(index);
        LocalFinalEditPlan.Scene scene = plan.scenes.get(index);
        boolean isFinalScene = index == plan.scenes.size() - 1;
        String script = scripts.get(index);
        long scroll = resolvedScrollFor(scene, page, isFinalScene);
        boolean embeddedText = sceneHasEmbeddedText(scene.number);

        if (adaptiveScenes.contains(scene.number)) {
            try {
                sourceTimeline = timelines.get(scene.number);
                sourcePage = Sample4AdaptiveArtwork.load(sources.get(index), page, sourceTimeline);
                if (sourceTimeline == null) {
                    sourceTimeline = Sample4SourceTimeline.create(scene, page, sourcePage.layout, isFinalScene);
                }
                for (Sample4ArtworkSlots.Part p : sourcePage.layout.parts) {
                    Sample4MotionPlan.Beat b = page.beats.get(p.beat);
                    supplements.add(p.supplement && b.icon != null ? Sample4NativeSketch.create(b) : null);
                }
            } catch (java.io.IOException e) {
                throw new IllegalStateException("Verified adaptive illustration changed", e);
            }
        }

        // Heading: max 5 essential words, Poppins Bold V2 (+17% readability), #15365B -> #008EAF.
        Map<String, Sample4WordSyncPlan.AlignedSpan> sceneWordTimestamps = wordAlignments.get(scene.number);
        List<Sample4WordAlignmentStore.AlignedWordEntry> sceneOrderedWords = orderedWordAlignments.get(scene.number);
        Sample4KeywordSelector.Selection headingSel = Sample4KeywordSelector.selectHeading(page.heading, embeddedText);
        if (!headingSel.suppressed && !headingSel.words.isEmpty()) {
            int hFont = Sample4Typography.desiredHeadingFontSize(headingSel.hasNumericFact());
            headingBlock = layoutWords(headingSel.words, W - Sample4Typography.SAFE_MARGIN_X * 2 - 48, hFont, 148, true);
            headingSync = Sample4WordSyncPlan.buildForPhrase(
                headingSel.words, scene, page.headingAt,
                Math.min(scroll - 45L, page.headingAt + Math.max(400L, headingSel.words.size() * 280L)),
                scroll, script, 0, true, headingSel.verbatimSpoken, sceneWordTimestamps, sceneOrderedWords
            );
        } else {
            headingBlock = null;
            headingSync = null;
        }

        // Cross-scene deduplication against the immediately preceding scene (non-numeric phrases only).
        Set<String> prevSceneLabels = new HashSet<>();
        if (index > 0) {
            Sample4MotionPlan.Page prevPage = pages.get(index - 1);
            String prevScript = scripts.get(index - 1);
            for (Sample4MotionPlan.Beat pb : prevPage.beats) {
                Sample4KeywordSelector.Selection ps = Sample4KeywordSelector.selectSemantic(
                    pb.label, prevScript, true, false, null, null
                );
                if (!ps.suppressed && !ps.text.isEmpty()) {
                    prevSceneLabels.add(ps.text.replaceAll("[?!.,;।…—–\\s]+", " ").trim().toLowerCase(java.util.Locale.ROOT));
                }
            }
        }

        Set<String> seenOnPage = new HashSet<>();
        int n = page.beats.size();
        int columns = Sample4PagePlan.layoutColumns(page.beats);
        int rows = (n + columns - 1) / columns;
        int width = (W - Sample4Typography.SAFE_MARGIN_X * 2) / columns - 28;
        int rowH = (int) ((H - bodyTop() - Sample4Typography.SAFE_MARGIN_BOTTOM) / rows);

        for (int i = 0; i < n; i++) {
            Sample4MotionPlan.Beat b = page.beats.get(i);
            boolean hasArt = b.icon != null || sourcePage != null;
            sketches.add(b.icon == null || sourcePage != null ? null : Sample4NativeSketch.create(b));

            Sample4KeywordSelector.Selection sel = Sample4KeywordSelector.selectSemantic(
                b.label, script, hasArt, embeddedText, seenOnPage, prevSceneLabels
            );
            int font = Sample4Typography.desiredLabelFontSize(n, hasArt, sel.hasNumericFact());
            if (sel.suppressed || sel.words.isEmpty()) {
                labelBlocks.add(new WordBlock(Collections.emptyList(), 0f, 0f, font));
                prefixBlocks.add(null);
                wordPlans.add(Sample4WordSyncPlan.buildForPhrase(
                    Collections.emptyList(), scene, b.labelAt, b.phraseEnd, scroll, script, b.offset, false, false, null
                ));
            } else {
                long startAt = Sample4PagePlan.effectiveLabelAt(b, sourceTimeline, i);
                prefixBlocks.add(null);
                labelBlocks.add(layoutWords(sel.words, width, font, Math.max(54, Math.round(rowH * 0.36f)), n <= 3 && b.highlighted()));
                wordPlans.add(Sample4WordSyncPlan.buildForPhraseWithAnchor(
                    sel.words, scene, startAt, b.phraseEnd, scroll, script, b.offset, b.highlighted(),
                    sel.verbatimSpoken, sceneWordTimestamps, sceneOrderedWords,
                    b.orderedStartIdx, b.orderedEndIdx
                ));
            }
        }
        if (sourcePage != null) layoutSourceLabels(page);
        introSourceIndex = -1;
        introSketchIndex = -1;
        introSceneStart = scene.start;
        introScrollStart = scroll;
        long earliest = Long.MAX_VALUE;
        if (sourcePage != null) {
            // Only a genuine source illustration, never a supplemental symbol or a neighboring scene.
            for (int i = 0; i < sourcePage.illustrations.size(); i++) {
                if (sourcePage.illustrations.get(i) == null) continue;
                long at = sourceTimeline.reveals.get(i).start;
                if (at < earliest) {
                    earliest = at;
                    introSourceIndex = i;
                }
            }
        } else {
            for (int i = 0; i < sketches.size(); i++) {
                if (sketches.get(i) != null && page.beats.get(i).start < earliest) {
                    earliest = page.beats.get(i).start;
                    introSketchIndex = i;
                }
            }
        }
        // Keep already-timely artwork animations exactly as they were.
        long probe = Math.min(scroll - 1L, scene.start + 400L);
        if (introSourceIndex >= 0 && sourceTimeline.reveals.get(introSourceIndex).progress(probe) >= 0.55f)
            introSourceIndex = -1;
        if (introSketchIndex >= 0) {
            Sample4MotionPlan.Beat first = page.beats.get(introSketchIndex);
            if (probe >= first.start && (probe - first.start) / (float) Math.max(1L, first.fillEnd - first.start) >= 0.55f)
                introSketchIndex = -1;
        }
        recordBitmapFootprint();
    }

    private void layoutSourceLabels(Sample4MotionPlan.Page page) {
        int n = page.beats.size();
        float top = bodyTop();
        List<Sample4SourceTimeline.LabelGroup> groups = sourceTimeline.labelGroups(page);
        int maxStack = 1;
        for (Sample4SourceTimeline.LabelGroup group : groups) {
            maxStack = Math.max(maxStack, group.beats.size());
        }
        boolean anyVisibleText = false;
        int maxActiveLines = 0;
        for (WordBlock wb : labelBlocks) {
            if (!wb.isEmpty()) {
                anyVisibleText = true;
                maxActiveLines = Math.max(maxActiveLines, Math.max(1, Math.round(wb.height / Math.max(24f, wb.textSize * 1.15f))));
            }
        }
        // Adaptive content-aware text band: allocate more canvas height to illustrations
        // when labels are compact (1 line) or suppressed, eliminating excess empty space.
        float band;
        if (!anyVisibleText) {
            band = 24f;
        } else {
            float idealBand = 48f + (maxActiveLines == 1 ? 92f : 122f) * maxStack;
            band = Math.min((H - top) * 0.42f, Math.max(118f, idealBand));
        }

        float bottom = H - Sample4Typography.SAFE_MARGIN_BOTTOM - band;
        float available = Math.max(120f, bottom - top);
        Sample4ArtworkSlots.Bounds root = sourcePage.layout.canvas;
        float usableW = W - Sample4Typography.SAFE_MARGIN_X * 2f;
        artScale = Math.min(usableW / Math.max(1f, root.width()), available / Math.max(1f, root.height()));
        artLeft = (W - root.width() * artScale) / 2f;
        artTop = top + (available - root.height() * artScale) / 2f;
        sourceLabelCenters = new float[n];
        sourceLabelWidths = new float[n];
        sourceLabelTops = new float[n];
        sourceLabelScales = new float[n];

        float[] centers = new float[groups.size()];
        for (int i = 0; i < groups.size(); i++) {
            centers[i] = artLeft + (groups.get(i).center() - root.l) * artScale;
        }
        for (int g = 0; g < groups.size(); g++) {
            Sample4SourceTimeline.LabelGroup group = groups.get(g);
            float cx = centers[g];
            float left = g == 0 ? Sample4Typography.SAFE_MARGIN_X : (centers[g - 1] + cx) / 2f;
            float right = g == groups.size() - 1 ? W - Sample4Typography.SAFE_MARGIN_X : (cx + centers[g + 1]) / 2f;
            float cell = Math.max(80f, right - left - 24f);
            float labelCx = (left + right) / 2f;
            float labelTop = artTop + (group.bottom - root.t) * artScale + 24f;
            float room = Math.max(44f, H - Sample4Typography.SAFE_MARGIN_BOTTOM - labelTop);

            int activeInGroup = 0;
            for (int i : group.beats) if (!labelBlocks.get(i).isEmpty()) activeInGroup++;
            int budget = Math.max(36, (int) (room / Math.max(1, activeInGroup) - 12f));
            float total = 0f;
            for (int i : group.beats) {
                Sample4WordSyncPlan wp = wordPlans.get(i);
                if (wp.isEmpty()) continue;
                List<String> words = new ArrayList<>(wp.words.size());
                boolean hasNum = false;
                for (Sample4WordSyncPlan.WordTiming wt : wp.words) {
                    words.add(wt.word);
                    if (wt.word.codePoints().anyMatch(cp -> Character.isDigit(cp) || cp == '₹' || cp == '%')) hasNum = true;
                }
                int font = Sample4Typography.desiredLabelFontSize(n == 1 ? 1 : groups.size(), true, hasNum);
                WordBlock wb = layoutWords(words, (int) cell, font, Math.max(34, budget), false);
                labelBlocks.set(i, wb);
                total += wb.height + 14f;
            }
            float fitted = Math.min(1f, room / Math.max(1f, total + 12f));
            float y = labelTop;
            for (int i : group.beats) {
                sourceLabelCenters[i] = labelCx;
                sourceLabelWidths[i] = cell;
                sourceLabelTops[i] = y;
                sourceLabelScales[i] = fitted;
                WordBlock wb = labelBlocks.get(i);
                if (!wb.isEmpty()) y += (wb.height + 14f) * fitted;
            }
        }
    }

    /**
     * Renders complete Unicode-shaped words with left-to-right scroll-in reveal and smooth
     * post-spoken Navy (#15365B) -> Cyan (#008EAF) color highlight. No boxes, shadows, or ribbons.
     */
    private void drawWordBlock(Canvas c, WordBlock block, Sample4WordSyncPlan sync, float cx, float top, long ms) {
        if (block == null || block.isEmpty() || sync == null || sync.isEmpty()) return;
        float originX = cx - block.width / 2f;
        int count = Math.min(block.items.size(), sync.words.size());
        float slidePx = Math.max(28f, block.textSize * 0.85f);

        for (int i = 0; i < count; i++) {
            Sample4WordSyncPlan.WordTiming wt = sync.words.get(i);
            if (!wt.isVisible(ms)) continue;
            float reveal = wt.revealProgress(ms);
            if (reveal <= 0f) continue;

            WordLayout wl = block.items.get(i);
            float offsetX = -slidePx * (1f - reveal);
            int color = wt.colorAt(ms, NAVY, CYAN);
            TextPaint tp = makePaint(block.textSize, color);
            tp.setAlpha(Math.round(255f * reveal));

            c.save();
            // Clip cleanly to the word slot during scroll-in so neighbors never overlap.
            float pad = Math.max(6f, block.textSize * 0.25f);
            float clipLeft = originX + wl.x - pad;
            float clipTop = top + wl.top - pad;
            float clipRight = originX + wl.x + wl.width + pad;
            float clipBottom = top + wl.bottom + pad;
            c.clipRect(clipLeft, clipTop, clipRight, clipBottom);
            c.drawText(wl.word, originX + wl.x + offsetX, top + wl.baselineY, tp);
            c.restore();
        }
    }

    private void drawArrow(Canvas c, float x, float y, float width, float progress) {
        if (progress <= 0 || width < 24) return;
        Path curve = new Path();
        curve.moveTo(x - width / 2, y + 7);
        float tip = Math.min(23, width * 0.40f);
        curve.quadTo(x - width * 0.12f, y - 17, x + width / 2 - tip * 0.6f, y - 3);
        PathMeasure measure = new PathMeasure(curve, false);
        Path reveal = new Path();
        measure.getSegment(0, measure.getLength() * progress, reveal, true);
        paint.setColor(CYAN);
        paint.setStrokeWidth(8);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStyle(Paint.Style.STROKE);
        c.drawPath(reveal, paint);
        paint.setStyle(Paint.Style.FILL);
        if (progress > 0.8f) {
            int alpha = Math.round(255 * (progress - 0.8f) / 0.2f);
            paint.setAlpha(Math.min(255, alpha));
            Path head = new Path();
            head.moveTo(x + width / 2, y - 3);
            head.lineTo(x + width / 2 - tip, y - 3 - tip * 0.65f);
            head.lineTo(x + width / 2 - tip, y - 3 + tip * 0.65f);
            head.close();
            c.drawPath(head, paint);
            paint.setAlpha(255);
        }
    }

    private void drawSourcePage(Canvas c, Sample4MotionPlan.Page page, long ms, SceneTrace trace) {
        int n = page.beats.size();
        Sample4ArtworkSlots.Bounds root = sourcePage.layout.canvas;
        List<Sample4ArtworkSlots.Part> parts = sourcePage.layout.parts;
        for (int i = 0; i < parts.size(); i++) {
            Sample4ArtworkSlots.Part part = parts.get(i);
            float semantic = sourceTimeline.reveals.get(i).progress(ms);
            float progress = i == introSourceIndex
                ? Sample4IntroArtwork.progress(introSceneStart, introScrollStart, ms, semantic)
                : semantic;
            if (progress <= 0) continue;
            if (trace != null) {
                if (semantic > 0f) trace.recordIcon(part.beat, ms);
                if (progress > semantic && progress >= 0.55f) trace.recordIntroArtwork(ms);
            }
            Sample4ArtworkSlots.Bounds q = part.bounds;
            RectF d = new RectF(
                artLeft + (q.l - root.l) * artScale,
                artTop + (q.t - root.t) * artScale,
                artLeft + (q.r - root.l) * artScale,
                artTop + (q.b - root.t) * artScale
            );
            Sample4AdaptiveArtwork.Illustration a = sourcePage.illustrations.get(i);
            if (a != null) {
                a.draw(c, d, progress, paint, deterministicFallback);
            } else if (supplements.get(i) != null) {
                Sample4NativeSketch extra = supplements.get(i);
                float ew = Math.min(d.width() * 0.68f, d.height() * 0.68f * extra.aspect());
                float eh = ew / extra.aspect();
                extra.draw(c, new RectF(d.centerX() - ew / 2, d.centerY() - eh / 2, d.centerX() + ew / 2, d.centerY() + eh / 2), progress);
            }
        }
        for (int i = 0; i < n; i++) {
            WordBlock wb = labelBlocks.get(i);
            if (wb.isEmpty()) continue;
            Sample4WordSyncPlan wp = wordPlans.get(i);
            if (trace != null && wp != null && !wp.isEmpty() && wp.words.get(0).isVisible(ms)) {
                trace.recordText(i, ms);
            }
            float cx = sourceLabelCenters[i], y = sourceLabelTops[i];
            c.save();
            c.scale(sourceLabelScales[i], sourceLabelScales[i], cx, y);
            drawWordBlock(c, wb, wp, cx, y, ms);
            c.restore();
        }
    }

    @Override
    public Bitmap getBitmap(long timeUs) {
        long ms = (timeUs + timeOffsetUs) / 1000L;
        int index = loaded;
        if (index < 0 || ms < plan.scenes.get(index).start || ms >= plan.scenes.get(index).end) {
            int lo = 0, hi = plan.scenes.size() - 1;
            while (lo < hi) {
                int mid = (lo + hi) / 2;
                if (ms < plan.scenes.get(mid).end) hi = mid;
                else lo = mid + 1;
            }
            index = lo;
        }
        if (index != loaded) load(index);
        Canvas c = new Canvas(frame);
        paint.setAlpha(255);
        paint.setStyle(Paint.Style.FILL);
        c.drawBitmap(backdrop, 0, 0, paint);
        LocalFinalEditPlan.Scene scene = plan.scenes.get(index);
        boolean isFinalScene = index == plan.scenes.size() - 1;
        Sample4MotionPlan.Page page = pages.get(index);
        SceneTrace trace = traceFor(scene, page.beats.size());
        trace.framesRendered++;
        if (ms > trace.lastRenderedMs) trace.lastRenderedMs = ms;
        long authEnd = Sample4PagePlan.authoritativeSpeechEnd(scene, page);
        long scrollStartMs = resolvedScrollFor(scene, page, isFinalScene);
        float scroll = Sample4PagePlan.scrollForStart(scene, isFinalScene, scrollStartMs, ms);
        if (scroll > 0f && trace.transitionStartMs < 0L) trace.transitionStartMs = ms;
        if (scroll >= 1f) {
            if (trace.transitionEndMs < 0L) trace.transitionEndMs = ms;
            return frame;
        }
        if (isFinalScene && ms >= Math.max(scene.speechEnd(), authEnd) && trace.settledFrameStartMs < 0L) {
            trace.settledFrameStartMs = ms;
        }

        c.save();
        float[] offset = Sample4PagePlan.scrollOffsetForStart(scene, index, plan.scenes.size(), scrollStartMs, ms);
        c.translate(offset[0], offset[1]);
        if (headingBlock != null && !headingBlock.isEmpty()) {
            drawWordBlock(c, headingBlock, headingSync, W / 2f, Sample4Typography.SAFE_MARGIN_TOP + 8f, ms);
        }
        if (sourcePage != null) {
            drawSourcePage(c, page, ms, trace);
            c.restore();
            return frame;
        }
        int n = page.beats.size();
        int columns = Sample4PagePlan.layoutColumns(page.beats);
        int rows = (n + columns - 1) / columns;
        float cell = (W - Sample4Typography.SAFE_MARGIN_X * 2f) / columns;
        float bodyTop = bodyTop();
        float rowH = (H - bodyTop - Sample4Typography.SAFE_MARGIN_BOTTOM) / rows;
        float[] rowLabelHeights = new float[rows];
        for (int i = 0; i < n; i++) {
            rowLabelHeights[i / columns] = Math.max(rowLabelHeights[i / columns], labelBlocks.get(i).height);
        }
        for (int i = 0; i < n; i++) {
            Sample4MotionPlan.Beat beat = page.beats.get(i);
            float semantic = ms < beat.start ? 0f :
                Math.max(0.02f, Math.min(1f, (ms - beat.start) / (float) Math.max(1, beat.fillEnd - beat.start)));
            float progress = i == introSketchIndex
                ? Sample4IntroArtwork.progress(introSceneStart, introScrollStart, ms, semantic)
                : semantic;
            if (progress <= 0f) continue;
            if (ms >= beat.start) trace.recordIcon(i, ms);
            if (progress > semantic && progress >= 0.55f) trace.recordIntroArtwork(ms);
            int row = i / columns, col = i % columns;
            int count = Math.min(columns, n - row * columns);
            float cx = W / 2f + (col - (count - 1) / 2f) * cell;
            float y = bodyTop + rowH * row;
            WordBlock wb = labelBlocks.get(i);
            Sample4NativeSketch sketch = sketches.get(i);
            float aspect = aspect(i);
            float baseline = Sample4PagePlan.rowBaseline(y, rowH, rowLabelHeights[row]);
            float maxW = Sample4PagePlan.iconWidth(n, cell);
            float maxH = Sample4PagePlan.iconHeight(rowH, y, baseline);
            if (aspect > 0) {
                float iconW = Math.min(maxW, maxH * aspect);
                float iconH = iconW / aspect;
                if (ms >= beat.start && col > 0 && aspect(i - 1) > 0) {
                    float previousW = Math.min(maxW, maxH * aspect(i - 1));
                    float left = cx - cell + previousW / 2 + 9;
                    float right = cx - iconW / 2 - 9;
                    drawArrow(c, (left + right) / 2, baseline - Math.min(iconH, maxH) * 0.45f,
                        Math.min(110, right - left), Sample4PagePlan.ease((ms - beat.start) / 260f));
                }
                RectF dest = new RectF(cx - iconW / 2, baseline - iconH, cx + iconW / 2, baseline);
                sketch.draw(c, dest, progress);
            }
            if (ms >= beat.start && !wb.isEmpty()) {
                Sample4WordSyncPlan wp = wordPlans.get(i);
                if (wp != null && !wp.isEmpty() && wp.words.get(0).isVisible(ms)) {
                    trace.recordText(i, ms);
                }
                float top = aspect <= 0 ? y + (rowH - wb.height) / 2f : baseline + Math.min(22f, rowH * 0.035f);
                top = Math.min(top, y + rowH - wb.height - 35f);
                drawWordBlock(c, wb, wp, cx, top, ms);
            }
        }
        c.restore();
        return frame;
    }

    @Override
    public void release() throws VideoFrameProcessingException {
        try {
            super.release();
        } finally {
            clearSourceArt();
            if (!frame.isRecycled()) frame.recycle();
            if (!backdrop.isRecycled()) backdrop.recycle();
        }
    }
}

