package com.jarvis.ai;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.media.ExifInterface;
import java.io.File;
import org.json.JSONObject;
import org.junit.Test;

/**
 * Pure-JVM regression tests for automatic 1920x1080 landscape normalization of Sample 4
 * source illustrations (portrait, square, non-16:9 landscape, EXIF-rotated, and 133-scene mix).
 */
public class Sample4ImageNormalizerTest {

    @Test
    public void alreadyUpright16x9DoesNotNeedNormalization() {
        int[][] sizes = {
            {1920, 1080},
            {2048, 1152},
            {1280, 720},
            {3840, 2160}
        };
        for (int[] s : sizes) {
            assertEquals(Sample4ImageNormalizer.STATUS_ALREADY_16X9,
                Sample4ImageNormalizer.classify(s[0], s[1], ExifInterface.ORIENTATION_NORMAL));
            assertEquals(Sample4ImageNormalizer.STATUS_ALREADY_16X9,
                Sample4ImageNormalizer.classify(s[0], s[1], ExifInterface.ORIENTATION_UNDEFINED));
            assertFalse(Sample4ImageNormalizer.needsNormalization(s[0], s[1], ExifInterface.ORIENTATION_NORMAL));
        }
    }

    @Test
    public void portraitImagesFitProportionallyInside1920x1080WithWhitePillarbox() {
        assertEquals(Sample4ImageNormalizer.STATUS_NORMALIZED_PORTRAIT,
            Sample4ImageNormalizer.classify(1080, 1440, ExifInterface.ORIENTATION_NORMAL));
        assertTrue(Sample4ImageNormalizer.needsNormalization(1080, 1440, ExifInterface.ORIENTATION_NORMAL));

        Sample4ImageNormalizer.FitRect fit34 = Sample4ImageNormalizer.computeFitRect(1080, 1440, 1920, 1080);
        assertEquals(1080f, fit34.height(), 0.01f);
        assertEquals(810f, fit34.width(), 0.01f);
        assertEquals(555f, fit34.left, 0.01f);
        assertEquals(1365f, fit34.right, 0.01f);
        assertEquals(0f, fit34.top, 0.01f);
        assertEquals(1080f, fit34.bottom, 0.01f);
        // Exact aspect ratio preserved (no stretch or crop).
        assertEquals(1080f / 1440f, fit34.width() / fit34.height(), 0.001f);

        Sample4ImageNormalizer.FitRect fit916 = Sample4ImageNormalizer.computeFitRect(720, 1280, 1920, 1080);
        assertEquals(1080f, fit916.height(), 0.01f);
        assertEquals(607.5f, fit916.width(), 0.05f);
        assertTrue(fit916.left > 0f && fit916.right < 1920f);
        assertEquals(720f / 1280f, fit916.width() / fit916.height(), 0.001f);
    }

    @Test
    public void squareImagesCenterExactlyInside1920x1080() {
        assertEquals(Sample4ImageNormalizer.STATUS_NORMALIZED_SQUARE,
            Sample4ImageNormalizer.classify(1024, 1024, ExifInterface.ORIENTATION_NORMAL));
        assertTrue(Sample4ImageNormalizer.needsNormalization(1024, 1024, ExifInterface.ORIENTATION_NORMAL));

        Sample4ImageNormalizer.FitRect fit = Sample4ImageNormalizer.computeFitRect(1024, 1024, 1920, 1080);
        assertEquals(1080f, fit.width(), 0.01f);
        assertEquals(1080f, fit.height(), 0.01f);
        assertEquals(420f, fit.left, 0.01f);
        assertEquals(1500f, fit.right, 0.01f);
        assertEquals(0f, fit.top, 0.01f);
        assertEquals(1080f, fit.bottom, 0.01f);
    }

    @Test
    public void non16x9LandscapeImagesPadWithoutCroppingOrDistortion() {
        // 4:3 landscape
        assertEquals(Sample4ImageNormalizer.STATUS_NORMALIZED_LANDSCAPE_PAD,
            Sample4ImageNormalizer.classify(1600, 1200, ExifInterface.ORIENTATION_NORMAL));
        Sample4ImageNormalizer.FitRect fit43 = Sample4ImageNormalizer.computeFitRect(1600, 1200, 1920, 1080);
        assertEquals(1080f, fit43.height(), 0.01f);
        assertEquals(1440f, fit43.width(), 0.01f);
        assertEquals(240f, fit43.left, 0.01f);
        assertEquals(1680f, fit43.right, 0.01f);
        assertEquals(4f / 3f, fit43.width() / fit43.height(), 0.001f);

        // Ultrawide 21:9-ish landscape (letterbox top & bottom)
        assertEquals(Sample4ImageNormalizer.STATUS_NORMALIZED_LANDSCAPE_PAD,
            Sample4ImageNormalizer.classify(2560, 1080, ExifInterface.ORIENTATION_NORMAL));
        Sample4ImageNormalizer.FitRect fitWide = Sample4ImageNormalizer.computeFitRect(2560, 1080, 1920, 1080);
        assertEquals(1920f, fitWide.width(), 0.01f);
        assertEquals(810f, fitWide.height(), 0.01f);
        assertEquals(0f, fitWide.left, 0.01f);
        assertEquals(135f, fitWide.top, 0.01f);
        assertEquals(2560f / 1080f, fitWide.width() / fitWide.height(), 0.001f);
    }

    @Test
    public void exifOrientationsSwapDimensionsAndTriggerCorrection() {
        assertTrue(Sample4ImageNormalizer.swapsDimensions(ExifInterface.ORIENTATION_ROTATE_90));
        assertTrue(Sample4ImageNormalizer.swapsDimensions(ExifInterface.ORIENTATION_ROTATE_270));
        assertTrue(Sample4ImageNormalizer.swapsDimensions(ExifInterface.ORIENTATION_TRANSPOSE));
        assertTrue(Sample4ImageNormalizer.swapsDimensions(ExifInterface.ORIENTATION_TRANSVERSE));
        assertFalse(Sample4ImageNormalizer.swapsDimensions(ExifInterface.ORIENTATION_ROTATE_180));
        assertFalse(Sample4ImageNormalizer.swapsDimensions(ExifInterface.ORIENTATION_FLIP_HORIZONTAL));
        assertFalse(Sample4ImageNormalizer.swapsDimensions(ExifInterface.ORIENTATION_FLIP_VERTICAL));

        // Raw 1920x1080 rotated 90 deg becomes effective 1080x1920 portrait.
        int[] eff90 = Sample4ImageNormalizer.effectiveDimensions(1920, 1080, ExifInterface.ORIENTATION_ROTATE_90);
        assertEquals(1080, eff90[0]);
        assertEquals(1920, eff90[1]);
        assertEquals(Sample4ImageNormalizer.STATUS_NORMALIZED_PORTRAIT,
            Sample4ImageNormalizer.classify(1920, 1080, ExifInterface.ORIENTATION_ROTATE_90));

        // Raw 1080x1920 rotated 270 deg becomes effective 1920x1080 landscape, still needs EXIF baking.
        int[] eff270 = Sample4ImageNormalizer.effectiveDimensions(1080, 1920, ExifInterface.ORIENTATION_ROTATE_270);
        assertEquals(1920, eff270[0]);
        assertEquals(1080, eff270[1]);
        assertEquals(Sample4ImageNormalizer.STATUS_NORMALIZED_EXIF_CORRECTED,
            Sample4ImageNormalizer.classify(1080, 1920, ExifInterface.ORIENTATION_ROTATE_270));

        // Upside-down or mirrored 16:9 images must still be normalized to upright pixels.
        assertEquals(Sample4ImageNormalizer.STATUS_NORMALIZED_EXIF_CORRECTED,
            Sample4ImageNormalizer.classify(1920, 1080, ExifInterface.ORIENTATION_ROTATE_180));
        assertEquals(Sample4ImageNormalizer.STATUS_NORMALIZED_EXIF_CORRECTED,
            Sample4ImageNormalizer.classify(1920, 1080, ExifInterface.ORIENTATION_FLIP_HORIZONTAL));
        assertEquals(Sample4ImageNormalizer.STATUS_NORMALIZED_EXIF_CORRECTED,
            Sample4ImageNormalizer.classify(1920, 1080, ExifInterface.ORIENTATION_FLIP_VERTICAL));
    }

    @Test
    public void mixed133SceneBatchAllNormalizeToExact1920x1080WithoutFailure() {
        int[][] samples = {
            {2048, 1152, ExifInterface.ORIENTATION_NORMAL},      // Meta AI 16:9
            {1080, 1440, ExifInterface.ORIENTATION_NORMAL},      // 3:4 portrait
            {1024, 1024, ExifInterface.ORIENTATION_NORMAL},      // 1:1 square
            {1600, 1200, ExifInterface.ORIENTATION_NORMAL},      // 4:3 landscape
            {2560, 1080, ExifInterface.ORIENTATION_NORMAL},      // ultrawide
            {1920, 1080, ExifInterface.ORIENTATION_ROTATE_90},   // EXIF portrait
            {1080, 1920, ExifInterface.ORIENTATION_ROTATE_270},  // EXIF landscape
            {1920, 1080, ExifInterface.ORIENTATION_ROTATE_180},  // EXIF flipped
            {1280, 720, ExifInterface.ORIENTATION_NORMAL}        // 720p 16:9
        };
        int normalizedCount = 0;
        for (int scene = 1; scene <= 133; scene++) {
            int[] s = samples[(scene - 1) % samples.length];
            int[] eff = Sample4ImageNormalizer.effectiveDimensions(s[0], s[1], s[2]);
            String status = Sample4ImageNormalizer.classify(s[0], s[1], s[2]);
            if (!Sample4ImageNormalizer.STATUS_ALREADY_16X9.equals(status)) {
                normalizedCount++;
            }
            Sample4ImageNormalizer.FitRect fit = Sample4ImageNormalizer.computeFitRect(
                eff[0], eff[1], Sample4ImageNormalizer.TARGET_WIDTH, Sample4ImageNormalizer.TARGET_HEIGHT
            );
            assertTrue("Scene " + scene + " left out of bounds", fit.left >= -0.01f);
            assertTrue("Scene " + scene + " top out of bounds", fit.top >= -0.01f);
            assertTrue("Scene " + scene + " right out of bounds", fit.right <= 1920.01f);
            assertTrue("Scene " + scene + " bottom out of bounds", fit.bottom <= 1080.01f);
            assertEquals("Scene " + scene + " aspect distorted",
                eff[0] / (float) eff[1], fit.width() / fit.height(), 0.002f);
            assertTrue(Sample4StyleProfile.isAspectRatio16By9(
                Sample4ImageNormalizer.TARGET_WIDTH, Sample4ImageNormalizer.TARGET_HEIGHT));
        }
        assertTrue("Expected mixed scenes to trigger normalization", normalizedCount > 90);
    }

    @Test
    public void normalizationMetaSerializesAuditFieldsAndDistinguishesReused() {
        Sample4ImageNormalizer.NormalizationMeta raw16x9 = new Sample4ImageNormalizer.NormalizationMeta(
            1, 2048, 1152, 2048, 1152, ExifInterface.ORIENTATION_NORMAL,
            "image/jpeg", 2048, 1152, Sample4ImageNormalizer.STATUS_ALREADY_16X9,
            "aaa", "aaa", new File("s1.jpg")
        );
        assertFalse(raw16x9.wasNormalized());
        assertEquals("2048x1152", raw16x9.origDims());

        Sample4ImageNormalizer.NormalizationMeta portrait = new Sample4ImageNormalizer.NormalizationMeta(
            113, 1080, 1440, 1080, 1440, ExifInterface.ORIENTATION_NORMAL,
            "image/webp", 1920, 1080,
            Sample4ImageNormalizer.STATUS_NORMALIZED_PORTRAIT + "_" + Sample4ImageNormalizer.STATUS_REUSED_NORMALIZED,
            "bbb", "ccc", new File("s113_norm.png")
        );
        assertTrue(portrait.wasNormalized());
        JSONObject json = portrait.toJson();
        assertEquals(113, json.optInt("sceneNumber"));
        assertEquals(1080, json.optInt("origWidth"));
        assertEquals(1440, json.optInt("origHeight"));
        assertEquals(1080, json.optInt("effectiveWidth"));
        assertEquals(1440, json.optInt("effectiveHeight"));
        assertEquals(0.75, json.optDouble("aspectRatio"), 0.001);
        assertEquals("image/webp", json.optString("format"));
        assertEquals(1920, json.optInt("normalizedWidth"));
        assertEquals(1080, json.optInt("normalizedHeight"));
        assertEquals("bbb", json.optString("sourceSha256"));
        assertEquals("ccc", json.optString("normalizedSha256"));
        assertTrue(json.optString("status").contains("NORMALIZED_PORTRAIT"));
    }
}
