package com.jarvis.ai;

import org.junit.Test;
import java.util.Arrays;
import static org.junit.Assert.*;

public class Sample4IntroArtworkTest {
    @Test public void lateNarrationNeverLeavesEachNewSceneBlank() {
        // Different scene offsets simulate sequential scenes, part boundaries and seeks.
        for (long start : new long[]{0L, 5017L, 10938L, 320148L}) {
            long scroll = start + 4800L;
            assertEquals(0f, Sample4IntroArtwork.progress(start, scroll, start, 0f), 0f);
            assertTrue(Sample4IntroArtwork.progress(start, scroll, start + 233L, 0f) >= .8f);
            assertEquals(.8f, Sample4IntroArtwork.progress(start, scroll, start + 3500L, 0f), .001f);
            assertEquals(.8f, Sample4IntroArtwork.progress(start, scroll, start + 3700L, .2f), .001f);
            assertEquals(.9f, Sample4IntroArtwork.progress(start, scroll, start + 4100L, .9f), .001f);
            assertEquals(1f, Sample4IntroArtwork.progress(start, scroll, scroll, 1f), 0f);
        }
    }

    @Test public void shortSceneKeepsLeadInAndCanShowArtworkBeforeScroll() {
        assertEquals(0f, Sample4IntroArtwork.progress(0, 240, 0, 0f), 0f);
        assertTrue(Sample4IntroArtwork.progress(0, 240, 130, 0f) >= .8f);
        assertEquals(1f, Sample4IntroArtwork.progress(0, 240, 240, 1f), 0f);
        assertEquals(-1L, Sample4IntroArtwork.earlyCheckMs(0, 240));
        assertEquals(1500L, Sample4IntroArtwork.earlyCheckMs(1000, 4000));
    }

    @Test public void preFixFinalCannotBeReusedForNewNativeRender() throws Exception {
        org.json.JSONObject old = new org.json.JSONObject();
        assertFalse(LocalFinalVideoService.canReuseFinalForIntroPolicy(old, true));
        assertTrue(LocalFinalVideoService.canReuseFinalForIntroPolicy(old, false));
        old.put("sceneIntroPolicy", Sample4IntroArtwork.POLICY);
        assertTrue(LocalFinalVideoService.canReuseFinalForIntroPolicy(old, true));
    }

    private static Sample4EncodedVisualVerifier.FrameSampleResult frame(long at, boolean visible) {
        Sample4EncodedVisualVerifier.PixelMetrics pixels = visible
            ? new Sample4EncodedVisualVerifier.PixelMetrics(129600, 12000, .0926, .031, .025, .88)
            : new Sample4EncodedVisualVerifier.PixelMetrics(129600, 0, 0, 0, 0, 1);
        return new Sample4EncodedVisualVerifier.FrameSampleResult(at, at, true, true, pixels,
            true, true, "calibrated", Sample4EncodedVisualVerifier.FAIL_CLASS_NONE, -1);
    }

    @Test public void lateImageCannotPassJustBecauseSettledFramesAreVisible() {
        Sample4EncodedVisualVerifier.SceneVerificationResult old =
            Sample4EncodedVisualVerifier.evaluateSceneSamples(2, 1, 3000, 4000,
                Arrays.asList(frame(500, false), frame(3000, true), frame(3900, true)));
        assertTrue(old.passed()); // Original evaluator tolerates one blank edge.
        Sample4EncodedVisualVerifier.SceneVerificationResult guarded =
            Sample4EncodedVisualVerifier.requireIntroArtwork(old, 500);
        assertFalse(guarded.passed());
        assertFalse(guarded.pixelVerified);
        assertTrue(guarded.diagnostic.contains("INTRO_ARTWORK_BLANK"));
        Sample4EncodedVisualVerifier.SceneVerificationResult good =
            Sample4EncodedVisualVerifier.evaluateSceneSamples(2, 1, 3000, 4000,
                Arrays.asList(frame(500, true), frame(3000, true), frame(3900, true)));
        assertTrue(Sample4EncodedVisualVerifier.requireIntroArtwork(good, 500).pixelVerified);
    }
}
