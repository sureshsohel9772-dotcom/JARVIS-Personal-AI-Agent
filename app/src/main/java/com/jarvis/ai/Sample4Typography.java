package com.jarvis.ai;

import android.content.Context;
import android.graphics.Typeface;
import android.os.Build;
import androidx.core.content.res.ResourcesCompat;
import java.util.Locale;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * Approved Sample 3D typography specification and offline bundled Poppins Bold (700) loader.
 *
 * Version 1012 (V2):
 * - Same authentic bundled Poppins Bold (weight 700) Devanagari + Latin font (SIL OFL 1.1).
 * - Colors: Navy Blue #15365B (primary) -> Cyan Blue #008EAF (highlight) on clean white #FFFFFF.
 * - Zero text boxes, shadows, gradients, outlines, or decorative ribbons.
 * - Improved readability (~15-20% larger default scale where space permits) with safe 16:9 mobile
 *   margins and subtle prominence for important numerical facts.
 */
final class Sample4Typography {

    static final String SPEC_ID = "SAMPLE_3D_POPPINS_BOLD_V2";
    static final String LEGACY_SPEC_ID_V1 = "SAMPLE_3D_POPPINS_BOLD_V1";
    static final String FONT_FAMILY = "Poppins";
    static final String FONT_RESOURCE_NAME = "poppins_bold";
    static final int FONT_WEIGHT = 700;
    static final String LICENSE_NAME = "SIL Open Font License 1.1";
    static final String LICENSE_ASSET_PATH = "licenses/POPPINS_OFL.txt";

    /** Approved Sample 3D primary text color: Navy Blue #15365B. */
    static final int COLOR_PRIMARY_NAVY = 0xFF15365B;
    /** Approved Sample 3D highlighted text color: Cyan Blue #008EAF. */
    static final int COLOR_HIGHLIGHT_CYAN = 0xFF008EAF;
    /** Approved clean white Sample 4 canvas background. */
    static final int COLOR_CANVAS_WHITE = 0xFFFFFFFF;
    /** Approved muted secondary qualifier color (navy-slate, no decorative boxes). */
    static final int COLOR_QUALIFIER = 0xFF335473;

    /** Safe 16:9 YouTube mobile playback margins (1920x1080 canvas). */
    static final int SAFE_MARGIN_X = 72;
    static final int SAFE_MARGIN_TOP = 46;
    static final int SAFE_MARGIN_BOTTOM = 48;

    /** Minimum readable font size floor (px on 1920x1080) to prevent tiny mobile text. */
    static final int MIN_READABLE_FONT_PX = 24;

    /** Subtle prominence factor applied to numeric/currency/percentage labels when space permits. */
    static final float NUMERIC_PROMINENCE_SCALE = 1.10f;

    /** No unnecessary boxes, ribbons, shadows, gradients, or decorative text effects. */
    static final boolean ALLOW_TEXT_BOXES = false;
    static final boolean ALLOW_TEXT_SHADOWS = false;
    static final boolean ALLOW_TEXT_GRADIENTS = false;
    static final boolean ALLOW_DECORATIVE_RIBBONS = false;

    static final Locale HINDI_LOCALE = new Locale("hi", "IN");

    private static volatile Typeface cachedPoppinsBold;

    private Sample4Typography() {}

    /** Computes the Version 1012 (+15-20%) adaptive desired font size for a scene slot. */
    static int desiredLabelFontSize(int itemCount, boolean hasArt, boolean hasNumericFact) {
        int base;
        if (itemCount <= 1) {
            base = hasArt ? 88 : 120; // V1: 74 / 104 (+15-19%)
        } else if (itemCount <= 3) {
            base = 72; // V1: 62 (+16%)
        } else if (itemCount <= 5) {
            base = 62; // V1: 54 (+15%)
        } else {
            base = 52; // V1: 44 (+18%)
        }
        if (hasNumericFact) {
            base = Math.round(base * NUMERIC_PROMINENCE_SCALE);
        }
        return Math.min(132, base);
    }

    /** Computes the Version 1012 heading desired font size (+17% over V1 82px). */
    static int desiredHeadingFontSize(boolean hasNumericFact) {
        int base = 96;
        return hasNumericFact ? Math.min(108, Math.round(base * 1.06f)) : base;
    }

    /** Loads the authentic bundled Poppins Bold (weight 700) typeface offline. */
    static Typeface loadPoppinsBold(Context context) {
        Typeface existing = cachedPoppinsBold;
        if (existing != null) {
            return existing;
        }
        if (context == null) {
            return Typeface.create("sans-serif", Typeface.BOLD);
        }
        synchronized (Sample4Typography.class) {
            if (cachedPoppinsBold != null) {
                return cachedPoppinsBold;
            }
            Typeface loaded = null;
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    loaded = context.getResources().getFont(R.font.poppins_bold);
                } else {
                    loaded = ResourcesCompat.getFont(context, R.font.poppins_bold);
                }
            } catch (RuntimeException ignored) {
                loaded = null;
            }
            if (loaded != null) {
                cachedPoppinsBold = loaded;
                return loaded;
            }
            return Typeface.create("sans-serif", Typeface.BOLD);
        }
    }

    /** Linearly interpolates ARGB color channels (used for smooth navy #15365B -> cyan #008EAF highlight). */
    static int interpolateColor(int fromArgb, int toArgb, float progress) {
        float t = Math.max(0f, Math.min(1f, progress));
        int fa = (fromArgb >>> 24) & 0xFF, fr = (fromArgb >>> 16) & 0xFF, fg = (fromArgb >>> 8) & 0xFF, fb = fromArgb & 0xFF;
        int ta = (toArgb >>> 24) & 0xFF, tr = (toArgb >>> 16) & 0xFF, tg = (toArgb >>> 8) & 0xFF, tb = toArgb & 0xFF;
        int a = Math.round(fa + (ta - fa) * t);
        int r = Math.round(fr + (tr - fr) * t);
        int g = Math.round(fg + (tg - fg) * t);
        int b = Math.round(fb + (tb - fb) * t);
        return (a << 24) | (r << 16) | (g << 8) | b;
    }

    /** Stable fingerprint fragment included in render checkpoint keys to prevent stale segment reuse. */
    static String checkpointFingerprint() {
        return SPEC_ID
            + "|font=" + FONT_RESOURCE_NAME + ":" + FONT_WEIGHT
            + "|primary=" + String.format(Locale.ROOT, "%06X", COLOR_PRIMARY_NAVY & 0xFFFFFF)
            + "|highlight=" + String.format(Locale.ROOT, "%06X", COLOR_HIGHLIGHT_CYAN & 0xFFFFFF)
            + "|maxWords=" + Sample4KeywordSelector.MAX_WORDS
            + "|scale=V2_PLUS16|layout=CONTENT_AWARE_V2|semantic=PHRASE_V2"
            + "|safeMargin=" + SAFE_MARGIN_X + "x" + SAFE_MARGIN_TOP
            + "|boxes=0|shadows=0|gradients=0|wordScroll=L2R_V2";
    }

    static JSONObject toMetadataJson() {
        JSONObject o = new JSONObject();
        try {
            o.put("specId", SPEC_ID);
            o.put("fontFamily", FONT_FAMILY);
            o.put("fontResource", "res/font/" + FONT_RESOURCE_NAME + ".ttf");
            o.put("fontWeight", FONT_WEIGHT);
            o.put("devanagariSupported", true);
            o.put("offlineBundled", true);
            o.put("license", LICENSE_NAME);
            o.put("licenseAsset", LICENSE_ASSET_PATH);
            o.put("primaryColorHex", "#15365B");
            o.put("highlightColorHex", "#008EAF");
            o.put("canvasBackgroundHex", "#FFFFFF");
            o.put("maxWordsPerIllustration", Sample4KeywordSelector.MAX_WORDS);
            o.put("fontScalePolicy", "ADAPTIVE_PLUS_15_TO_20_PERCENT_SAFE_MARGINS");
            o.put("minReadableFontPx", MIN_READABLE_FONT_PX);
            o.put("numericProminenceScale", NUMERIC_PROMINENCE_SCALE);
            o.put("safeMarginX", SAFE_MARGIN_X);
            o.put("safeMarginTop", SAFE_MARGIN_TOP);
            o.put("safeMarginBottom", SAFE_MARGIN_BOTTOM);
            o.put("allowTextBoxes", ALLOW_TEXT_BOXES);
            o.put("allowTextShadows", ALLOW_TEXT_SHADOWS);
            o.put("allowTextGradients", ALLOW_TEXT_GRADIENTS);
            o.put("checkpointFingerprint", checkpointFingerprint());
        } catch (JSONException ignored) {}
        return o;
    }
}
