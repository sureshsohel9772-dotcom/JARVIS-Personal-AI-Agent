package com.jarvis.ai;

import java.util.Locale;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * Approved Sample 4 video editing, animation, sound-effect, transition, and export profile.
 * Applied automatically to Step 8 final rendering, prompt preparation, and Step 9 verification
 * for all current and future YouTube projects.
 */
public final class Sample4StyleProfile {

    public static final String PROFILE_ID = "APPROVED_SAMPLE_4";
    public static final String PROFILE_VERSION = "1.0";

    /** Exact sound-effect volume level relative to original voice-over (15%). */
    public static final float SFX_VOLUME_RATIO = 0.15f;
    /** Original Hindi voice-over stays completely clear, unaltered, at 100% level. */
    public static final float VOICE_OVER_VOLUME_RATIO = 1.00f;
    /** Strictly zero background music. */
    public static final boolean ALLOW_BACKGROUND_MUSIC = false;

    /** Approved YouTube aspect ratio (16:9). */
    public static final double TARGET_ASPECT_RATIO = 16.0 / 9.0;
    public static final double ASPECT_RATIO_TOLERANCE = 0.04;
    /** Minimum acceptable export height for high-quality MP4 verification (720p min, 1080p+ preferred). */
    public static final int MIN_EXPORT_HEIGHT = 720;
    public static final int PREFERRED_EXPORT_WIDTH = 1920;
    public static final int PREFERRED_EXPORT_HEIGHT = 1080;
    public static final int PREFERRED_FRAME_RATE = 30;
    public static final int PREFERRED_VIDEO_BITRATE = 8_000_000;
    public static final int PREFERRED_AUDIO_BITRATE = 192_000;
    public static final int PREFERRED_SAMPLE_RATE = 44_100;

    /** Maximum allowed A/V duration drift between final MP4 and untouched Hindi voice-over (ms). */
    public static final long MAX_AV_SYNC_DRIFT_MS = 1_500L;
    /** Target A/V sync drift for Sample 4 exports where device codecs permit (<= 100ms). */
    public static final long TARGET_AV_SYNC_DRIFT_MS = 100L;

    /** Progressive reveal pacing rules (no jitter/zoom-shake/flashing/random transitions). */
    public static final long MIN_REVEAL_GAP_MS = 320L;
    public static final long DEFAULT_TRANSITION_MS = 520L;
    public static final long MIN_ANIMATION_HOLD_TAIL_MS = 250L;
    public static final boolean ALLOW_RANDOM_TRANSITIONS = false;
    public static final boolean ALLOW_ZOOM_SHAKE_OR_FLASH = false;
    public static final boolean WHOLE_PAGE_SCROLL_OFF_TRANSITION = true;

    public enum SfxType {
        SOFT_POP,
        CLICK,
        WHOOSH,
        SWIPE
    }

    public enum TransitionType {
        NONE,
        WHOLE_PAGE_SCROLL_LEFT,
        WHOLE_PAGE_SCROLL_UP
    }

    private Sample4StyleProfile() {
    }

    /** Returns true when width x height satisfies the approved 16:9 ratio within tolerance. */
    public static boolean isAspectRatio16By9(int width, int height) {
        if (width <= 0 || height <= 0) {
            return false;
        }
        double actual = width / (double) height;
        return Math.abs(actual - TARGET_ASPECT_RATIO) <= ASPECT_RATIO_TOLERANCE;
    }

    /**
     * Resolves the highest available even-aligned 16:9 output dimensions from source clip resolutions
     * without downscaling genuine 1080p/1440p/4K sources unnecessarily (capped at 3840x2160).
     */
    public static int[] resolveTargetResolution(int maxSourceWidth, int maxSourceHeight) {
        int baseH = Math.max(maxSourceHeight, 0);
        int baseW = Math.max(maxSourceWidth, 0);
        // Derive target height preserving highest source resolution along 16:9.
        int height;
        if (baseW > 0 && baseH > 0) {
            int fittedH = Math.min(baseH, (int) Math.round(baseW / TARGET_ASPECT_RATIO));
            height = Math.max(PREFERRED_EXPORT_HEIGHT, fittedH);
        } else {
            height = PREFERRED_EXPORT_HEIGHT;
        }
        height = Math.min(height, 2160);
        // Round to multiple of 16/2 for clean H.264 macroblock alignment.
        int evenH = Math.max(2, (height / 2) * 2);
        int evenW = Math.max(2, ((int) Math.round(evenH * TARGET_ASPECT_RATIO) / 2) * 2);
        return new int[]{evenW, evenH};
    }

    /** Alternates smooth, disciplined whole-page scroll transitions (never random). */
    public static TransitionType transitionForSceneIndex(int sceneIndex, int totalScenes) {
        if (sceneIndex >= totalScenes - 1) {
            return TransitionType.NONE;
        }
        return (sceneIndex % 2 == 0)
            ? TransitionType.WHOLE_PAGE_SCROLL_LEFT
            : TransitionType.WHOLE_PAGE_SCROLL_UP;
    }

    /** Serializes the active Sample 4 production specification into workflow_artifacts.json. */
    public static JSONObject toMetadataJson() {
        JSONObject obj = new JSONObject();
        try {
            obj.put("profileId", PROFILE_ID);
            obj.put("version", PROFILE_VERSION);
            obj.put("sfxVolumeRatio", (double) SFX_VOLUME_RATIO);
            obj.put("sfxVolumePercent", Math.round(SFX_VOLUME_RATIO * 100f));
            obj.put("voiceOverVolumeRatio", (double) VOICE_OVER_VOLUME_RATIO);
            obj.put("voiceOverUnchanged", true);
            obj.put("backgroundMusicAllowed", ALLOW_BACKGROUND_MUSIC);
            obj.put("aspectRatio", "16:9");
            obj.put("wholePageScrollTransition", WHOLE_PAGE_SCROLL_OFF_TRANSITION);
            obj.put("allowRandomTransitions", ALLOW_RANDOM_TRANSITIONS);
            obj.put("allowZoomShakeOrFlash", ALLOW_ZOOM_SHAKE_OR_FLASH);
            obj.put("minRevealGapMs", MIN_REVEAL_GAP_MS);
            obj.put("transitionDurationMs", DEFAULT_TRANSITION_MS);
            obj.put("targetAvSyncDriftMs", TARGET_AV_SYNC_DRIFT_MS);
            obj.put("maxAvSyncDriftMs", MAX_AV_SYNC_DRIFT_MS);
            obj.put("summary", String.format(
                Locale.US,
                "Sample 4 | 16:9 | SFX %d%% (pop/click/whoosh/swipe) | No BGM | Target A/V drift <=%dms | Original Hindi VO untouched",
                Math.round(SFX_VOLUME_RATIO * 100f),
                TARGET_AV_SYNC_DRIFT_MS
            ));
        } catch (JSONException ignored) {
        }
        return obj;
    }
}
