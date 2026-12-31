package com.jarvis.ai;

import java.util.Locale;

/**
 * V1546 pure-Java multi-signal Meta AI conversation identity and verified-badge verifier.
 *
 * Designed specifically to solve the real Moto G96 5G (Android 16) failure where WhatsApp Clone
 * renders the official blue verified checkmark badge as an unlabeled graphical element beside
 * the "Meta AI" header (shifting Y under edge-to-edge cutouts and supporting both light and
 * dark headers), while strictly rejecting fake Meta AI contacts, personal chats, and groups.
 *
 * Privacy-safe: diagnostics contain only counts, bounds, RGB/signal flags, and reason codes —
 * never unrelated chat titles or message contents.
 */
final class WhatsAppMetaAiIdentityVerifier {

    // Primary verification methods (for live diagnostics & regression assertions).
    static final String METHOD_ACCESSIBILITY_LABEL = "ACCESSIBILITY_LABEL";
    static final String METHOD_ACCESSIBILITY_BADGE_NODE_ID = "ACCESSIBILITY_BADGE_NODE_ID";
    static final String METHOD_VISUAL_HEADER_BADGE_ANCHORED = "VISUAL_HEADER_BADGE_ANCHORED";
    static final String METHOD_VISUAL_HEADER_BADGE_GLOBAL = "VISUAL_HEADER_BADGE_GLOBAL";
    static final String METHOD_MULTI_SIGNAL_ADJACENT_NODE = "MULTI_SIGNAL_ADJACENT_BADGE_NODE";
    static final String METHOD_MULTI_SIGNAL_CONTINUITY = "MULTI_SIGNAL_VERIFIED_CONTINUITY";
    static final String METHOD_NONE = "NONE";

    // Explicit failure reasons.
    static final String REASON_OK = "";
    static final String REASON_BADGE_NOT_VERIFIED = "META_AI_BADGE_NOT_VERIFIED";
    static final String REASON_FAKE_OR_NON_META_TITLE = "FAKE_OR_NON_META_TITLE";
    static final String REASON_HEADER_CONFLICT = "HEADER_CONFLICT_REJECTED";
    static final String REASON_UNVERIFIED_GROUP_OR_PERSONAL = "UNVERIFIED_GROUP_OR_PERSONAL_CHAT";

    // Mandatory V1546 diagnostic event names.
    static final String EVENT_BADGE_DIAGNOSTICS = "BADGE_CANDIDATE_DIAGNOSTICS";
    static final String EVENT_BADGE_VERIFIED = "META_AI_BADGE_VERIFIED";

    // Trusted row-click continuity window (ms).
    static final long CONTINUITY_TTL_MS = 90_000L;

    private WhatsAppMetaAiIdentityVerifier() {}

    /** Pure-Java rectangle so JVM unit tests run without Android Rect stubs. */
    static final class Bounds {
        final int left;
        final int top;
        final int right;
        final int bottom;

        Bounds(int left, int top, int right, int bottom) {
            this.left = left;
            this.top = top;
            this.right = right;
            this.bottom = bottom;
        }

        boolean isEmpty() { return right <= left || bottom <= top; }
        int width() { return Math.max(0, right - left); }
        int height() { return Math.max(0, bottom - top); }
        int centerX() { return (left + right) / 2; }
        int centerY() { return (top + bottom) / 2; }
        String toCompact() { return "[" + left + "," + top + "][" + right + "," + bottom + "]"; }
    }

    /** Header signals extracted from AccessibilityNodeInfo (no private chat body text). */
    static final class HeaderSignals {
        final boolean hasExactMetaTitle;
        final boolean hasAccessibleBadgeLabel;
        final boolean hasBadgeResourceId;
        final boolean hasAdjacentUnlabeledBadgeNode;
        final boolean hasPersonalOrGroupConflict;
        final boolean hasFakeTitleVariant;
        final Bounds metaTitleBounds;
        final Bounds badgeNodeBounds;
        final int headerNodesInspected;
        final int unlabeledGraphicCandidates;
        final String matchedResourceId;
        final String conflictNote;

        HeaderSignals(
            boolean hasExactMetaTitle,
            boolean hasAccessibleBadgeLabel,
            boolean hasBadgeResourceId,
            boolean hasAdjacentUnlabeledBadgeNode,
            boolean hasPersonalOrGroupConflict,
            boolean hasFakeTitleVariant,
            Bounds metaTitleBounds,
            Bounds badgeNodeBounds,
            int headerNodesInspected,
            int unlabeledGraphicCandidates,
            String matchedResourceId,
            String conflictNote
        ) {
            this.hasExactMetaTitle = hasExactMetaTitle;
            this.hasAccessibleBadgeLabel = hasAccessibleBadgeLabel;
            this.hasBadgeResourceId = hasBadgeResourceId;
            this.hasAdjacentUnlabeledBadgeNode = hasAdjacentUnlabeledBadgeNode;
            this.hasPersonalOrGroupConflict = hasPersonalOrGroupConflict;
            this.hasFakeTitleVariant = hasFakeTitleVariant;
            this.metaTitleBounds = metaTitleBounds != null ? metaTitleBounds : new Bounds(0, 0, 0, 0);
            this.badgeNodeBounds = badgeNodeBounds != null ? badgeNodeBounds : new Bounds(0, 0, 0, 0);
            this.headerNodesInspected = headerNodesInspected;
            this.unlabeledGraphicCandidates = unlabeledGraphicCandidates;
            this.matchedResourceId = matchedResourceId != null ? matchedResourceId : "";
            this.conflictNote = conflictNote != null ? conflictNote : "";
        }
    }

    /**
     * Continuity token captured strictly when V1545 clicked a verified "Meta AI" row in the
     * Chats screen inside the same WhatsApp Clone package & project.
     */
    static final class RowClickContinuity {
        final String projectId;
        final String targetPackage;
        final int sourceWindowId;
        final long clickedElapsedMs;
        final boolean rowBadgeVerified;

        RowClickContinuity(
            String projectId,
            String targetPackage,
            int sourceWindowId,
            long clickedElapsedMs,
            boolean rowBadgeVerified
        ) {
            this.projectId = projectId != null ? projectId : "";
            this.targetPackage = targetPackage != null ? targetPackage : "";
            this.sourceWindowId = sourceWindowId;
            this.clickedElapsedMs = clickedElapsedMs;
            this.rowBadgeVerified = rowBadgeVerified;
        }

        boolean isValid(String expectedProjectId, String actualPackage, long nowElapsedMs) {
            if (!rowBadgeVerified || clickedElapsedMs <= 0L) return false;
            if (expectedProjectId == null || expectedProjectId.isEmpty() || !expectedProjectId.equals(projectId)) {
                return false;
            }
            if (actualPackage == null || actualPackage.isEmpty() || !actualPackage.equalsIgnoreCase(targetPackage)) {
                return false;
            }
            long age = nowElapsedMs - clickedElapsedMs;
            return age >= 0L && age <= CONTINUITY_TTL_MS;
        }
    }

    /** Result of scanning the header bitmap for the Meta AI blue verified badge & avatar ring. */
    static final class BadgeScanResult {
        final boolean blueBadgeFound;
        final boolean anchoredToTitle;
        final boolean avatarRingFound;
        final boolean lightHeaderBackground;
        final boolean rejectedSolidBlueNoCheck;
        final int badgeLeft;
        final int badgeTop;
        final int badgeRight;
        final int badgeBottom;
        final int bestBluePixels;
        final int bestWhiteCheckPixels;
        final int bestUniformRingPixels;
        final int avatarAccentPixels;
        final String scanNote;

        BadgeScanResult(
            boolean blueBadgeFound,
            boolean anchoredToTitle,
            boolean avatarRingFound,
            boolean lightHeaderBackground,
            boolean rejectedSolidBlueNoCheck,
            int badgeLeft,
            int badgeTop,
            int badgeRight,
            int badgeBottom,
            int bestBluePixels,
            int bestWhiteCheckPixels,
            int bestUniformRingPixels,
            int avatarAccentPixels,
            String scanNote
        ) {
            this.blueBadgeFound = blueBadgeFound;
            this.anchoredToTitle = anchoredToTitle;
            this.avatarRingFound = avatarRingFound;
            this.lightHeaderBackground = lightHeaderBackground;
            this.rejectedSolidBlueNoCheck = rejectedSolidBlueNoCheck;
            this.badgeLeft = badgeLeft;
            this.badgeTop = badgeTop;
            this.badgeRight = badgeRight;
            this.badgeBottom = badgeBottom;
            this.bestBluePixels = bestBluePixels;
            this.bestWhiteCheckPixels = bestWhiteCheckPixels;
            this.bestUniformRingPixels = bestUniformRingPixels;
            this.avatarAccentPixels = avatarAccentPixels;
            this.scanNote = scanNote != null ? scanNote : "";
        }

        static BadgeScanResult empty(String note) {
            return new BadgeScanResult(false, false, false, true, false, 0, 0, 0, 0, 0, 0, 0, 0, note);
        }

        String badgeBoundsCompact() {
            return "[" + badgeLeft + "," + badgeTop + "][" + badgeRight + "," + badgeBottom + "]";
        }
    }

    /** Final multi-signal identity verdict with detailed privacy-safe diagnostics. */
    static final class IdentityResult {
        final boolean verified;
        final String primaryMethod;
        final String failureReason;
        final boolean hasExactMetaTitle;
        final boolean hasAccessibleBadgeLabel;
        final boolean hasBadgeResourceId;
        final boolean hasAdjacentUnlabeledBadgeNode;
        final boolean hasVisualBlueBadge;
        final boolean hasVisualAvatarRing;
        final boolean hasTrustedRowClickContinuity;
        final String candidateDiagnostics;

        IdentityResult(
            boolean verified,
            String primaryMethod,
            String failureReason,
            boolean hasExactMetaTitle,
            boolean hasAccessibleBadgeLabel,
            boolean hasBadgeResourceId,
            boolean hasAdjacentUnlabeledBadgeNode,
            boolean hasVisualBlueBadge,
            boolean hasVisualAvatarRing,
            boolean hasTrustedRowClickContinuity,
            String candidateDiagnostics
        ) {
            this.verified = verified;
            this.primaryMethod = primaryMethod != null ? primaryMethod : METHOD_NONE;
            this.failureReason = failureReason != null ? failureReason : "";
            this.hasExactMetaTitle = hasExactMetaTitle;
            this.hasAccessibleBadgeLabel = hasAccessibleBadgeLabel;
            this.hasBadgeResourceId = hasBadgeResourceId;
            this.hasAdjacentUnlabeledBadgeNode = hasAdjacentUnlabeledBadgeNode;
            this.hasVisualBlueBadge = hasVisualBlueBadge;
            this.hasVisualAvatarRing = hasVisualAvatarRing;
            this.hasTrustedRowClickContinuity = hasTrustedRowClickContinuity;
            this.candidateDiagnostics = candidateDiagnostics != null ? candidateDiagnostics : "";
        }
    }

    // ---- Resource ID & label helpers (strict anti-spoofing) ----

    static boolean isVerifiedBadgeResourceId(String viewId) {
        if (viewId == null || viewId.isEmpty()) return false;
        String id = viewId.toLowerCase(Locale.ROOT);
        int slash = id.indexOf(":id/");
        String local = slash >= 0 ? id.substring(slash + 4) : id;
        // Reject generic/unrelated indicators (status, unread, call, security, mute, etc.).
        if (local.contains("unread") || local.contains("mute") || local.contains("pin")
            || local.contains("call") || local.contains("video") || local.contains("search")
            || local.contains("notification") || local.contains("online") || local.contains("typing")
            || local.contains("security") || local.contains("encrypt") || local.contains("counter")
            || local.contains("message") || local.contains("avatar") || local.contains("photo")) {
            return false;
        }
        return local.equals("verified")
            || local.equals("verified_badge")
            || local.equals("verified_icon")
            || local.equals("badge")
            || local.equals("official_badge")
            || local.equals("meta_ai_badge")
            || local.equals("ai_badge")
            || local.equals("contact_badge")
            || local.equals("toolbar_badge")
            || local.equals("header_badge")
            || local.equals("blue_tick")
            || local.equals("verification_badge")
            || local.equals("verified_checkmark")
            || local.endsWith("_verified_badge")
            || local.endsWith("_verified_icon")
            || local.contains("meta_ai_verified");
    }

    /**
     * Checks whether a visible header subtitle/node indicates a personal contact, phone number,
     * group chat, community, or impersonated account.
     */
    static boolean isPersonalOrGroupConflictLabel(CharSequence raw) {
        if (raw == null) return false;
        String s = raw.toString().replaceAll("\\s+", " ").trim().toLowerCase(Locale.ROOT);
        if (s.isEmpty()) return false;
        if (s.equals("last seen") || s.startsWith("last seen ")
            || s.equals("online") || s.equals("typing...") || s.equals("typing…")
            || s.contains("members") || s.contains("participants")
            || s.contains("tap here for group info") || s.contains("tap here for contact info")
            || s.contains("group info") || s.contains("community")
            || s.contains("broadcast list") || s.contains("you, ")
            || s.matches(".*\\+?\\d{2,4}[\\s-]?\\d{4,6}[\\s-]?\\d{3,6}.*")) {
            return true;
        }
        return false;
    }

    /**
     * Flags spoofing titles that contain "meta ai" as a substring without being the exact official title
     * (e.g., "Meta AI Fan", "Meta AI Group", "Ask Meta AI", "Meta AI Support").
     */
    static boolean isFakeMetaTitleVariant(CharSequence raw) {
        if (raw == null) return false;
        String s = raw.toString().replaceAll("\\s+", " ").trim().toLowerCase(Locale.ROOT);
        if (s.isEmpty()) return false;
        if (WhatsAppCloneAccessProbe.isMetaLabel(s)) return false;
        return s.contains("meta ai");
    }

    /**
     * Geometry check: returns true if an unlabeled graphical node (e.g. ImageView/View with no text
     * and no contentDescription) sits immediately beside the live "Meta AI" header title node at
     * verified badge size.
     */
    static boolean isAdjacentUnlabeledBadgeGeometry(Bounds title, Bounds candidate) {
        if (title == null || candidate == null || title.isEmpty() || candidate.isEmpty()) return false;
        int th = Math.max(12, title.height());
        int cw = candidate.width();
        int ch = candidate.height();
        // Badge must be compact & roughly square (never a wide toolbar or tall container).
        int minDim = Math.max(10, Math.round(th * 0.25f));
        int maxDim = Math.round(th * 1.95f);
        if (cw < minDim || cw > maxDim || ch < minDim || ch > maxDim) return false;
        float aspect = cw / (float) Math.max(1, ch);
        if (aspect < 0.60f || aspect > 1.65f) return false;
        // Must be immediately to the right of the "Meta AI" title (allowing minor kerning overlap).
        int minLeft = title.right - Math.max(8, Math.round(th * 0.35f));
        int maxLeft = title.right + Math.round(th * 1.80f);
        if (candidate.left < minLeft || candidate.left > maxLeft) return false;
        // Must share the title's vertical midline.
        return Math.abs(candidate.centerY() - title.centerY()) <= Math.round(th * 0.70f);
    }

    /**
     * Pure-Java density/theme-independent blue verified badge + Meta AI avatar ring detector.
     * Supports:
     *  - Header-anchored search immediately right of live "Meta AI" title bounds (any Moto G96 5G
     *    cutout, status bar height, DPI, or font scale).
     *  - Both light AND dark WhatsApp headers (uniform perimeter luminance, not hardcoded white).
     *  - Multiple official Meta AI blue tones (#0082FB, #1D9BF0, #0095F6, #138FE9, #0A84FF).
     *  - Strict interior white checkmark requirement (rejects solid blue circles, icons, banners).
     */
    static BadgeScanResult scanHeaderVisuals(
        WhatsAppViewerDownloadDetector.Pixels pixels,
        int bmpW,
        int bmpH,
        Bounds titleInBitmap
    ) {
        if (pixels == null || bmpW < 180 || bmpH < 240) {
            return BadgeScanResult.empty("BITMAP_TOO_SMALL");
        }
        int headerBottom = Math.min(bmpH - 1, Math.round(bmpH * 0.20f));
        boolean anchored = titleInBitmap != null && !titleInBitmap.isEmpty()
            && titleInBitmap.top >= 0 && titleInBitmap.bottom <= headerBottom + Math.round(bmpH * 0.04f);

        // Compute search rectangle for the blue verified checkmark badge.
        int sLeft, sTop, sRight, sBottom;
        int minRadius, maxRadius;
        if (anchored) {
            int th = Math.max(16, titleInBitmap.height());
            sLeft = Math.max(0, titleInBitmap.right - Math.round(th * 0.15f));
            sRight = Math.min(bmpW - 1, titleInBitmap.right + Math.round(th * 2.60f));
            sTop = Math.max(0, titleInBitmap.top - Math.round(th * 0.55f));
            sBottom = Math.min(bmpH - 1, titleInBitmap.bottom + Math.round(th * 0.55f));
            // Badge diameter is typically ~35%-105% of title line height.
            minRadius = Math.max(4, Math.round(th * 0.16f));
            maxRadius = Math.max(minRadius + 2, Math.round(Math.min(bmpW * 0.040f, th * 0.65f)));
        } else {
            sLeft = Math.round(bmpW * 0.24f);
            sRight = Math.min(bmpW - 1, Math.round(bmpW * 0.72f));
            sTop = Math.max(0, Math.round(bmpH * 0.02f));
            sBottom = Math.min(bmpH - 1, Math.round(bmpH * 0.17f));
            minRadius = Math.max(4, Math.round(bmpW * 0.011f));
            maxRadius = Math.max(minRadius + 2, Math.round(bmpW * 0.036f));
        }

        // Cover compact & high-DPI Moto G96 5G badge radii without gaps where the rim/ring miss.
        int rStep = Math.max(2, Math.round((maxRadius - minRadius) / 5f));
        java.util.ArrayList<Integer> radiiList = new java.util.ArrayList<>();
        for (int r = minRadius; r < maxRadius; r += rStep) radiiList.add(r);
        radiiList.add(maxRadius);
        int[] radii = new int[radiiList.size()];
        for (int i = 0; i < radiiList.size(); i++) radii[i] = radiiList.get(i);

        int step = Math.max(1, Math.round(bmpW / 360f));
        int bestBlue = 0;
        int bestWhite = 0;
        int bestRing = 0;
        boolean bestFound = false;
        boolean bestLight = true;
        boolean sawSolidBlueNoCheck = false;
        int bestL = 0, bestT = 0, bestR = 0, bestB = 0;

        for (int rad : radii) {
            int sampleStep = Math.max(1, Math.min(step, rad / 3));
            int pad = rad + Math.max(2, rad / 2);
            for (int cy = sTop + pad; cy <= sBottom - pad; cy += step) {
                for (int cx = sLeft + pad; cx <= sRight - pad; cx += step) {
                    // Fast center-region pre-check: must have blue badge pixels near (cx, cy).
                    int rimCheck = Math.max(2, Math.round(rad * 0.78f));
                    int quickBlue = 0;
                    if (isVerifiedBadgeBlue(pixels.color(cx + rimCheck, cy))) quickBlue++;
                    if (isVerifiedBadgeBlue(pixels.color(cx - rimCheck, cy))) quickBlue++;
                    if (isVerifiedBadgeBlue(pixels.color(cx, cy + rimCheck))) quickBlue++;
                    if (isVerifiedBadgeBlue(pixels.color(cx, cy - rimCheck))) quickBlue++;
                    if (quickBlue < 4) continue;

                    int blueCount = 0;
                    int innerWhite = 0;
                    int innerTotal = 0;
                    int diskTotal = 0;
                    int edgeBlue = 0;
                    int edgeTotal = 0;
                    int innerR = Math.max(1, Math.round(rad * 0.52f));
                    int innerRSq = innerR * innerR;
                    int edgeMinSq = Math.round((rad * 0.70f) * (rad * 0.70f));
                    int outerRing = rad + Math.max(2, Math.round(rad * 0.35f));

                    for (int dy = -rad; dy <= rad; dy += sampleStep) {
                        for (int dx = -rad; dx <= rad; dx += sampleStep) {
                            int distSq = dx * dx + dy * dy;
                            if (distSq > rad * rad) continue;
                            int c = pixels.color(cx + dx, cy + dy);
                            diskTotal++;
                            boolean isBlue = isVerifiedBadgeBlue(c);
                            if (isBlue) blueCount++;
                            if (distSq >= edgeMinSq) {
                                edgeTotal++;
                                if (isBlue) edgeBlue++;
                            }
                            if (distSq <= innerRSq) {
                                innerTotal++;
                                if (isCheckmarkWhite(c)) innerWhite++;
                            }
                        }
                    }

                    if (diskTotal < 9 || edgeTotal < 4) continue;
                    // Outer rim must be solidly blue so white header background cannot leak into innerWhite.
                    if (edgeBlue < Math.ceil(edgeTotal * 0.85f)) continue;
                    float blueRatio = blueCount / (float) diskTotal;
                    if (blueRatio < 0.42f) continue;

                    // Measure perimeter background consistency (supports BOTH light & dark headers!).
                    int ringTotal = 0;
                    int ringLight = 0;
                    int ringDark = 0;
                    int ringBlue = 0;
                    int[] offsets = {-outerRing, -Math.round(outerRing * 0.7f), 0, Math.round(outerRing * 0.7f), outerRing};
                    for (int ox : offsets) {
                        for (int oy : offsets) {
                            if (Math.abs(ox) < outerRing && Math.abs(oy) < outerRing) continue;
                            int px = cx + ox;
                            int py = cy + oy;
                            if (px < 0 || py < 0 || px >= bmpW || py >= bmpH) continue;
                            int c = pixels.color(px, py);
                            ringTotal++;
                            if (isVerifiedBadgeBlue(c)) ringBlue++;
                            int luma = luma(c);
                            if (luma >= 200) ringLight++;
                            else if (luma <= 65) ringDark++;
                        }
                    }
                    if (ringTotal < 10) continue;
                    // Reject large solid blue regions / banners.
                    if (ringBlue > ringTotal * 0.25f) continue;
                    int uniformBg = Math.max(ringLight, ringDark);
                    boolean lightBg = ringLight >= ringDark;
                    // Require at least 65% of perimeter to be uniform light or uniform dark header background.
                    if (uniformBg < Math.ceil(ringTotal * 0.65f)) continue;

                    if (blueCount > bestBlue) {
                        bestBlue = blueCount;
                        bestWhite = innerWhite;
                        bestRing = uniformBg;
                        bestLight = lightBg;
                    }

                    // Strict interior white checkmark guard: rejects solid blue circles without checkmarks!
                    if (blueRatio > 0.96f || innerWhite < 1 || innerWhite > Math.max(3, innerTotal * 0.70f)) {
                        sawSolidBlueNoCheck = true;
                        continue;
                    }

                    // Valid graphical blue verified badge detected!
                    if (!bestFound || (innerWhite > bestWhite) || (innerWhite == bestWhite && blueCount > bestBlue)) {
                        bestFound = true;
                        bestBlue = blueCount;
                        bestWhite = innerWhite;
                        bestRing = uniformBg;
                        bestLight = lightBg;
                        bestL = Math.max(0, cx - rad);
                        bestT = Math.max(0, cy - rad);
                        bestR = Math.min(bmpW, cx + rad);
                        bestB = Math.min(bmpH, cy + rad);
                    }
                }
            }
        }

        // Scan for Meta AI purple/magenta/blue gradient avatar ring in the header left band.
        int aLeft, aRight, aTop, aBottom;
        if (anchored) {
            int th = Math.max(16, titleInBitmap.height());
            aLeft = Math.max(0, titleInBitmap.left - Math.round(th * 3.8f));
            aRight = Math.max(aLeft + 1, titleInBitmap.left - Math.round(th * 0.15f));
            aTop = Math.max(0, titleInBitmap.top - Math.round(th * 0.9f));
            aBottom = Math.min(bmpH - 1, titleInBitmap.bottom + Math.round(th * 0.9f));
        } else {
            aLeft = Math.round(bmpW * 0.06f);
            aRight = Math.min(bmpW - 1, Math.round(bmpW * 0.30f));
            aTop = Math.max(0, Math.round(bmpH * 0.02f));
            aBottom = Math.min(bmpH - 1, Math.round(bmpH * 0.17f));
        }
        int avatarAccent = countMetaAvatarRingPixels(pixels, bmpW, bmpH, aLeft, aTop, aRight, aBottom, step);
        int minAvatarThreshold = Math.max(18, Math.round(28 * (bmpW / 360f)));
        boolean avatarFound = avatarAccent >= minAvatarThreshold;

        String note = bestFound
            ? ((anchored ? "ANCHORED_BLUE_BADGE" : "GLOBAL_BLUE_BADGE")
                + (bestLight ? "_LIGHT" : "_DARK"))
            : (sawSolidBlueNoCheck ? "REJECTED_SOLID_BLUE_NO_CHECK" : "NO_BLUE_BADGE_CLUSTER");

        return new BadgeScanResult(
            bestFound,
            anchored && bestFound,
            avatarFound,
            bestLight,
            sawSolidBlueNoCheck && !bestFound,
            bestL, bestT, bestR, bestB,
            bestBlue, bestWhite, bestRing, avatarAccent,
            note
        );
    }

    static int countMetaAvatarRingPixels(
        WhatsAppViewerDownloadDetector.Pixels pixels,
        int bmpW, int bmpH,
        int left, int top, int right, int bottom,
        int step
    ) {
        if (pixels == null || right <= left || bottom <= top) return 0;
        int s = Math.max(1, step);
        int count = 0;
        for (int y = Math.max(0, top); y < Math.min(bmpH, bottom); y += s) {
            for (int x = Math.max(0, left); x < Math.min(bmpW, right); x += s) {
                int c = pixels.color(x, y);
                int r = (c >> 16) & 255;
                int g = (c >> 8) & 255;
                int b = c & 255;
                // Meta AI iridescent ring spans purple/magenta/blue/cyan hues.
                boolean purple = b > 120 && r > 85 && b > g + 35 && r > g + 25;
                boolean brightBlueRing = b > 170 && r < 110 && g > 70 && b > g + 25;
                if (purple || brightBlueRing) count++;
            }
        }
        return count;
    }

    static boolean isVerifiedBadgeBlue(int argb) {
        int r = (argb >> 16) & 255;
        int g = (argb >> 8) & 255;
        int b = argb & 255;
        // Covers Meta AI / WhatsApp official blues: #0082FB, #1D9BF0, #0095F6, #138FE9, #0A84FF, #3897F0.
        return b >= 145 && r <= 125 && b > r + 40 && g > r + 15 && b >= g - 10;
    }

    static boolean isCheckmarkWhite(int argb) {
        int r = (argb >> 16) & 255;
        int g = (argb >> 8) & 255;
        int b = argb & 255;
        return r >= 180 && g >= 180 && b >= 180;
    }

    private static int luma(int argb) {
        int r = (argb >> 16) & 255;
        int g = (argb >> 8) & 255;
        int b = argb & 255;
        return (r * 299 + g * 587 + b * 114) / 1000;
    }

    /**
     * Evaluates ALL independent trusted signals together.
     *
     * Strict security policy:
     *  - Exact "Meta AI" header title is ALWAYS mandatory.
     *  - Any personal/group conflict or spoofing title variant ALWAYS rejects.
     *  - When the badge is inaccessible to AccessibilityNodeInfo, requires either:
     *      (a) Header-anchored or avatar-corroborated graphical blue checkmark badge, OR
     *      (b) Unlabeled adjacent graphical badge node corroborated by Meta AI avatar ring OR
     *          recent verified Chats-row click continuity in the same project/package, OR
     *      (c) Recent verified Chats-row click continuity corroborated by Meta AI avatar ring.
     *  - NEVER authorizes sending purely because the title says "Meta AI".
     */
    static IdentityResult evaluate(
        HeaderSignals header,
        BadgeScanResult visual,
        boolean trustedRowClickContinuity
    ) {
        BadgeScanResult scan = visual != null ? visual : BadgeScanResult.empty("NO_BITMAP");
        if (header == null) {
            return new IdentityResult(false, METHOD_NONE, REASON_FAKE_OR_NON_META_TITLE,
                false, false, false, false, scan.blueBadgeFound, scan.avatarRingFound,
                trustedRowClickContinuity, "header=null");
        }

        String diag = buildDiagnostics(header, scan, trustedRowClickContinuity);

        // Hard anti-spoofing gates:
        if (!header.hasExactMetaTitle) {
            return new IdentityResult(false, METHOD_NONE, REASON_FAKE_OR_NON_META_TITLE,
                false, header.hasAccessibleBadgeLabel, header.hasBadgeResourceId,
                header.hasAdjacentUnlabeledBadgeNode, scan.blueBadgeFound, scan.avatarRingFound,
                trustedRowClickContinuity, diag);
        }
        if (header.hasFakeTitleVariant || header.hasPersonalOrGroupConflict) {
            String reason = header.hasPersonalOrGroupConflict
                ? REASON_UNVERIFIED_GROUP_OR_PERSONAL
                : REASON_HEADER_CONFLICT;
            return new IdentityResult(false, METHOD_NONE, reason,
                true, header.hasAccessibleBadgeLabel, header.hasBadgeResourceId,
                header.hasAdjacentUnlabeledBadgeNode, scan.blueBadgeFound, scan.avatarRingFound,
                trustedRowClickContinuity, diag);
        }

        // Signal 1: Explicit verified accessibility label.
        if (header.hasAccessibleBadgeLabel) {
            return new IdentityResult(true, METHOD_ACCESSIBILITY_LABEL, REASON_OK,
                true, true, header.hasBadgeResourceId, header.hasAdjacentUnlabeledBadgeNode,
                scan.blueBadgeFound, scan.avatarRingFound, trustedRowClickContinuity, diag);
        }
        // Signal 2: Verified badge resource ID on a compact node beside the header title.
        if (header.hasBadgeResourceId) {
            return new IdentityResult(true, METHOD_ACCESSIBILITY_BADGE_NODE_ID, REASON_OK,
                true, false, true, header.hasAdjacentUnlabeledBadgeNode,
                scan.blueBadgeFound, scan.avatarRingFound, trustedRowClickContinuity, diag);
        }
        // Signal 3: Header-anchored graphical blue verified badge beside exact "Meta AI" title.
        if (scan.blueBadgeFound && scan.anchoredToTitle) {
            return new IdentityResult(true, METHOD_VISUAL_HEADER_BADGE_ANCHORED, REASON_OK,
                true, false, false, header.hasAdjacentUnlabeledBadgeNode,
                true, scan.avatarRingFound, trustedRowClickContinuity, diag);
        }
        // Signal 4: Unanchored global blue badge + Meta AI avatar ring (both required).
        if (scan.blueBadgeFound && scan.avatarRingFound) {
            return new IdentityResult(true, METHOD_VISUAL_HEADER_BADGE_GLOBAL, REASON_OK,
                true, false, false, header.hasAdjacentUnlabeledBadgeNode,
                true, true, trustedRowClickContinuity, diag);
        }
        // Signal 5: Unlabeled graphical badge node right beside "Meta AI" title + independent corroboration.
        if (header.hasAdjacentUnlabeledBadgeNode && (scan.avatarRingFound || trustedRowClickContinuity)) {
            return new IdentityResult(true, METHOD_MULTI_SIGNAL_ADJACENT_NODE, REASON_OK,
                true, false, false, true,
                scan.blueBadgeFound, scan.avatarRingFound, trustedRowClickContinuity, diag);
        }
        // Signal 6: Trusted verified Chats-row click continuity + Meta AI avatar ring in same header.
        if (trustedRowClickContinuity && scan.avatarRingFound) {
            return new IdentityResult(true, METHOD_MULTI_SIGNAL_CONTINUITY, REASON_OK,
                true, false, false, header.hasAdjacentUnlabeledBadgeNode,
                scan.blueBadgeFound, true, true, diag);
        }

        // Not enough independent verification signals — fail closed with full privacy-safe diagnostics.
        return new IdentityResult(false, METHOD_NONE, REASON_BADGE_NOT_VERIFIED,
            true, false, false, header.hasAdjacentUnlabeledBadgeNode,
            scan.blueBadgeFound, scan.avatarRingFound, trustedRowClickContinuity, diag);
    }

    private static String buildDiagnostics(HeaderSignals h, BadgeScanResult s, boolean continuity) {
        return "exactMeta=" + h.hasExactMetaTitle
            + ",nodeLabel=" + h.hasAccessibleBadgeLabel
            + ",badgeNodeId=" + h.hasBadgeResourceId
            + (h.matchedResourceId.isEmpty() ? "" : "(" + h.matchedResourceId + ")")
            + ",adjacentGraphic=" + h.hasAdjacentUnlabeledBadgeNode
            + ",unlabeledCands=" + h.unlabeledGraphicCandidates
            + ",headerNodes=" + h.headerNodesInspected
            + ",titleBounds=" + h.metaTitleBounds.toCompact()
            + ",conflict=" + h.hasPersonalOrGroupConflict
            + ",fakeTitle=" + h.hasFakeTitleVariant
            + ",visualBadge=" + s.blueBadgeFound
            + ",anchored=" + s.anchoredToTitle
            + ",badgeBounds=" + s.badgeBoundsCompact()
            + ",bluePx=" + s.bestBluePixels
            + ",whitePx=" + s.bestWhiteCheckPixels
            + ",ringPx=" + s.bestUniformRingPixels
            + ",lightHdr=" + s.lightHeaderBackground
            + ",solidBlueRejected=" + s.rejectedSolidBlueNoCheck
            + ",avatarRing=" + s.avatarRingFound
            + ",avatarPx=" + s.avatarAccentPixels
            + ",rowContinuity=" + continuity
            + ",scanNote=" + s.scanNote;
    }
}
