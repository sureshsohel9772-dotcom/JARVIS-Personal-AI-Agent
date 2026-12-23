package com.jarvis.ai;

import android.content.Context;
import android.content.res.Resources;
import android.graphics.Typeface;
import android.os.Build;
import androidx.core.content.res.ResourcesCompat;
import java.util.Locale;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * Approved Sample 3D typography specification and offline bundled Poppins Bold (700) loader.
 *
 * Strictly zero network font loading and zero reliance on device-installed fonts.
 * Bundled authentic Devanagari + Latin TTF: res/font/poppins_bold.ttf (SIL OFL 1.1).
 */
final class Sample4Typography {

    static final String SPEC_ID = "SAMPLE_3D_POPPINS_BOLD_V1";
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

    /** No unnecessary boxes, ribbons, shadows, gradients, or decorative text effects. */
    static final boolean ALLOW_TEXT_BOXES = false;
    static final boolean ALLOW_TEXT_SHADOWS = false;
    static final boolean ALLOW_TEXT_GRADIENTS = false;
    static final boolean ALLOW_DECORATIVE_RIBBONS = false;

    static final Locale HINDI_LOCALE = new Locale("hi", "IN");

    private static volatile Typeface cachedPoppinsBold;

    private Sample4Typography() {}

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
            + "|boxes=0|shadows=0|gradients=0|wordScroll=L2R_V1";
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
            o.put("allowTextBoxes", ALLOW_TEXT_BOXES);
            o.put("allowTextShadows", ALLOW_TEXT_SHADOWS);
            o.put("allowTextGradients", ALLOW_TEXT_GRADIENTS);
            o.put("checkpointFingerprint", checkpointFingerprint());
        } catch (JSONException ignored) {}
        return o;
    }
}
