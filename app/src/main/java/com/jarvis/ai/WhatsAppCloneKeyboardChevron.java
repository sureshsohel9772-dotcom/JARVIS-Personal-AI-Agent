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

    /** Marked system navigation button, never the chat toolbar Back or scroll control. */
    static boolean isKeyboardHideNavigationControl(String pkg, String id, String description,
        int left, int top, int right, int bottom, int width, int height, int[] visualArrow) {
        if (width <= 0 || height <= 0 || right <= left || bottom <= top) return false;
        if (!"com.android.systemui".equals(pkg) && !"com.google.android.inputmethod.latin".equals(pkg)
            && !"com.android.inputmethod.latin".equals(pkg)) return false;
        int cx = (left + right) / 2, cy = (top + bottom) / 2;
        if (cx < width * 0.62f || cx > width * 0.84f || cy < height * 0.92f
            || bottom > height * 1.02f || right - left > width * 0.34f
            || bottom - top > height * 0.12f) return false;
        String name = id == null ? "" : id.toLowerCase(java.util.Locale.ROOT);
        String label = description == null ? "" : description.trim().toLowerCase(java.util.Locale.ROOT);
        boolean knownId = name.endsWith(":id/back") || name.endsWith(":id/ime_back")
            || name.endsWith(":id/ime_hide") || name.endsWith(":id/hide_keyboard")
            || name.endsWith(":id/dismiss_keyboard") || name.endsWith(":id/keyboard_hide")
            || name.endsWith(":id/input_method_nav_back");
        boolean knownLabel = label.equals("back") || label.equals("hide keyboard")
            || label.equals("dismiss keyboard") || label.equals("close keyboard")
            || label.equals("कीबोर्ड छिपाएं") || label.equals("कीबोर्ड बंद करें");
        if (!knownId && !knownLabel) return false;
        if (visualArrow != null && visualArrow.length >= 2
            && (visualArrow[0] < left || visualArrow[0] >= right
                || visualArrow[1] < top || visualArrow[1] >= bottom)) return false;
        return true;
    }

    static boolean isLiftedComposer(int left, int top, int right, int bottom, int w, int h) {
        return w > 0 && h > 0 && right > left && bottom > top
            && right - left >= w * 0.25f && bottom - top <= h * 0.15f
            && top >= h * 0.35f && bottom < h * 0.82f;
    }

    /**
     * Per-prompt trigger: a verified Send dispatch followed by the same genuine chat's
     * cleared composer is enough to hide the IME. It is deliberately NOT image/submission proof.
     * A fresh instance is allocated for every scene, including automatic batch continuation.
     */
    static final class PostSendTrigger {
        private boolean dispatchAccepted;
        void onSendDispatchAccepted() { dispatchAccepted = true; }
        boolean wasDispatchAccepted() { return dispatchAccepted; }
        boolean ready(boolean verifiedOutgoing, boolean composerCleared, boolean genuineChat) {
            return genuineChat && (verifiedOutgoing || (dispatchAccepted && composerCleared));
        }
    }

    enum ComposerPosition { LIFTED, RETURNED, UNKNOWN }

    /** Missing or mid-animation bounds must never be mistaken for keyboard closed. */
    static ComposerPosition composerPosition(int left, int top, int right, int bottom, int w, int h) {
        if (isLiftedComposer(left, top, right, bottom, w, h)) return ComposerPosition.LIFTED;
        if (w > 0 && h > 0 && right > left && bottom > top && right - left >= w * 0.25f
            && top >= 0 && bottom >= h * 0.82f && bottom <= h * 1.02f) {
            return ComposerPosition.RETURNED;
        }
        return ComposerPosition.UNKNOWN;
    }

    static int nextClosedObservation(int previous, ComposerPosition position, boolean alignedIme) {
        return position == ComposerPosition.RETURNED && !alignedIme ? Math.min(2, previous + 1) : 0;
    }

    /** Two independent live geometry signals for the actual docked IME. */
    static boolean imeAlignedWithComposer(int composerBottom, int imeTop, int displayHeight) {
        return displayHeight > 0 && imeTop >= displayHeight * 0.35f
            && imeTop < displayHeight * 0.82f
            && composerBottom >= imeTop - displayHeight * 0.13f
            && composerBottom <= imeTop + displayHeight * 0.025f;
    }

    static boolean canInvokeImeHideAction(boolean sameGenuineChat, boolean liveLiftedComposer,
        boolean visibleDownChevron, boolean alignedIme) {
        return sameGenuineChat && liveLiftedComposer && (visibleDownChevron || alignedIme);
    }

    private static int luma(int color) {
        return (77 * ((color >>> 16) & 255) + 150 * ((color >>> 8) & 255) + 29 * (color & 255)) >> 8;
    }
}
