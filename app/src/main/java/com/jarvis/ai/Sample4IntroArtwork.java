package com.jarvis.ai;

/** An independent visual lead-in, never a narration/SFX or semantic word clock. */
final class Sample4IntroArtwork {
    static final String POLICY = "SAMPLE4_INTRO_ARTWORK_V1";
    private static final long LEAD_IN_MS = 100L;
    private static final long RAMP_MS = 120L;
    private static final float PREVIEW_PROGRESS = 0.80f;

    private Sample4IntroArtwork() {}

    /**
     * Leave the opening animation intact, but put a floor under the first real illustration.
     * The normal semantic reveal takes over monotonically; subsequent parts are unchanged.
     * This is derived from scene-local time, not a flag shared across scenes or render parts.
     */
    static float progress(long sceneStart, long scrollStart, long ms, float semanticProgress) {
        long span = scrollStart - sceneStart;
        if (span <= 0L || ms < sceneStart || ms >= scrollStart) return semanticProgress;
        long elapsed = ms - sceneStart;
        long lead = Math.min(LEAD_IN_MS, span / 6L);
        if (elapsed < lead) return semanticProgress;
        long ramp = Math.min(RAMP_MS, Math.max(1L, (span - lead) / 3L));
        float preview = PREVIEW_PROGRESS * Math.min(1f, (elapsed - lead + 1L) / (float) ramp);
        return Math.max(semanticProgress, preview);
    }

    /** Verify real artwork at an early frame well before the old multi-second white gaps. */
    static long earlyCheckMs(long sceneStart, long scrollStart) {
        return scrollStart - sceneStart >= 700L ? sceneStart + 500L : -1L;
    }
}
