package com.jarvis.ai;

/** Finds only a visible down-pointing Android navigation-bar keyboard-hide chevron.
 * Pure pixel geometry; never guesses a tap position or accepts a sideways Back icon. */
final class WhatsAppCloneKeyboardChevron {
    private WhatsAppCloneKeyboardChevron() {}

    static int[] find(int[] pixels, int width, int height, int stripTop) {
        if (pixels == null || width < 320 || height < width || stripTop < 0
            || stripTop >= height || (long) width * (height - stripTop) != pixels.length) return null;
        int left = Math.round(width * 0.62f), right = Math.round(width * 0.83f);
        int top = Math.round(height * 0.955f), bottom = Math.round(height * 0.99f);
        if (top < stripTop || bottom >= height) return null;
        int[] samples = {
            luma(pixels[(top - stripTop) * width + left]),
            luma(pixels[(top - stripTop) * width + right]),
            luma(pixels[(bottom - stripTop) * width + left]),
            luma(pixels[(bottom - stripTop) * width + right])
        };
        int bg = (samples[0] + samples[1] + samples[2] + samples[3]) / 4;
        for (int s : samples) if (Math.abs(s - bg) > 18) return null;
        int minX = right + 1, maxX = -1, minY = bottom + 1, maxY = -1, total = 0;
        for (int y = top; y <= bottom; y++) for (int x = left; x <= right; x++) {
            if (Math.abs(luma(pixels[(y - stripTop) * width + x]) - bg) < 35) continue;
            minX = Math.min(minX, x); maxX = Math.max(maxX, x);
            minY = Math.min(minY, y); maxY = Math.max(maxY, y);
            total++;
        }
        int w = maxX - minX + 1, h = maxY - minY + 1;
        if (w < width * 0.024f || w > width * 0.057f
            || h < height * 0.006f || h > height * 0.018f
            || w < h * 1.15f || w > h * 2.4f
            || total < w * h * 0.14f || total > w * h * 0.60f) return null;

        // A down-chevron has two separated upper arms and a centered lower point.
        int upperLeft = 0, upperRight = 0, upperCenter = 0, lower = 0, lowerCenter = 0;
        for (int y = minY; y <= maxY; y++) for (int x = minX; x <= maxX; x++) {
            if (Math.abs(luma(pixels[(y - stripTop) * width + x]) - bg) < 35) continue;
            float fx = (x - minX + 0.5f) / w;
            float fy = (y - minY + 0.5f) / h;
            if (fy < 0.34f) {
                if (fx < 0.34f) upperLeft++;
                else if (fx > 0.66f) upperRight++;
                else upperCenter++;
            }
            if (fy > 0.72f) {
                lower++;
                if (fx > 0.25f && fx < 0.75f) lowerCenter++;
            }
        }
        if (upperLeft < total * 0.12f || upperRight < total * 0.12f
            || upperCenter > (upperLeft + upperRight) * 0.15f
            || lower < total * 0.10f || lowerCenter < lower * 0.85f) return null;
        return new int[]{(minX + maxX) / 2, (minY + maxY) / 2};
    }

    private static int luma(int color) {
        return (77 * ((color >>> 16) & 255) + 150 * ((color >>> 8) & 255) + 29 * (color & 255)) >> 8;
    }
}
