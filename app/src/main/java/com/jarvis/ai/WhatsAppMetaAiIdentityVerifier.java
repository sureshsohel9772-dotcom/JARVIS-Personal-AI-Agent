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

    // Mandatory V1546/V1547 diagnostic event names.
    static final String EVENT_BADGE_DIAGNOSTICS = "BADGE_CANDIDATE_DIAGNOSTICS";
    static final String EVENT_BADGE_VERIFIED = "META_AI_BADGE_VERIFIED";
    static final String EVENT_MANUAL_SEND_HANDOFF = "MANUAL_SEND_HANDOFF";

    // Explicit failing-condition codes for V1547 precise reporting.
    static final String FAIL_COND_NONE = "NONE";
    static final String FAIL_COND_SCREEN_CAPTURE = "SCREEN_CAPTURE_FAILED";
    static final String FAIL_COND_MISSING_META_TITLE = "MISSING_EXACT_META_TITLE";
    static final String FAIL_COND_PERSONAL_OR_GROUP = "PERSONAL_OR_GROUP_CONFLICT";
    static final String FAIL_COND_FAKE_TITLE = "FAKE_META_TITLE_VARIANT";
    static final String FAIL_COND_SOLID_BLUE_NO_CHECK = "SOLID_BLUE_NO_WHITE_CHECK";
    static final String FAIL_COND_NO_BLUE_BADGE = "NO_BLUE_BADGE_IN_HEADER_BAND";
    static final String FAIL_COND_UNCORROBORATED_NODE = "UNCORROBORATED_UNLABELED_NODE";

    // Trusted row-click continuity window (ms).
    static final long CONTINUITY_TTL_MS = 90_000L;

    private WhatsAppMetaAiIdentityVerifier() {}

    /** Result of mapping Accessibility screen bounds into screenshot bitmap pixel coordinates. */
    static final class MappedBounds {
        final Bounds bounds;
        final String coordMode;

        MappedBounds(Bounds bounds, String coordMode) {
            this.bounds = bounds != null ? bounds : new Bounds(0, 0, 0, 0);
            this.coordMode = coordMode != null ? coordMode : "INVALID";
        }
    }

    /**
     * Maps AccessibilityNodeInfo screen bounds into screenshot bitmap coordinates WITHOUT
     * stretching inset Android 11-16 windows!
     *
     * On Moto G96 5G / Android 16 edge-to-edge devices, getBoundsInScreen() is already in
     * physical display pixels even when root window bounds exclude status/nav bars
     * (e.g. [0,108][1080,2280] inside a 1080x2400 takeScreenshot bitmap). Stretching
     * ((top - winTop) / winH) * bmpH corrupts Y by 70-120px and misses the badge completely.
     */
    static MappedBounds mapScreenBoundsToBitmap(
        int left, int top, int right, int bottom,
        int winLeft, int winTop, int winRight, int winBottom,
        int bmpW, int bmpH
    ) {
        if (bmpW <= 0 || bmpH <= 0 || right <= left || bottom <= top) {
            return new MappedBounds(new Bounds(0, 0, 0, 0), "INVALID");
        }
        int winW = Math.max(1, winRight - winLeft);
        int winH = Math.max(1, winBottom - winTop);
        // Case 1: Window sits inside physical display bitmap (status/nav bar insets only) -> 1:1 display coords!
        boolean fitsInsideBitmap = winLeft >= 0 && winTop >= 0
            && winRight <= bmpW && winBottom <= bmpH
            && left >= 0 && top >= 0 && right <= bmpW && bottom <= bmpH
            && winRight > Math.round(bmpW * 0.85f)
            && winBottom > Math.round(bmpH * 0.65f);
        if (fitsInsideBitmap) {
            return new MappedBounds(new Bounds(left, top, right, bottom), "IDENTITY_DISPLAY_COORDS");
        }
        // Case 2: Bitmap and window differ in scale (e.g. downscaled screenshot or rotated/virtual display).
        int sl = Math.round(((left - winLeft) / (float) winW) * bmpW);
        int st = Math.round(((top - winTop) / (float) winH) * bmpH);
        int sr = Math.round(((right - winLeft) / (float) winW) * bmpW);
        int sb = Math.round(((bottom - winTop) / (float) winH) * bmpH);
        sl = Math.max(0, Math.min(bmpW - 1, sl));
        st = Math.max(0, Math.min(bmpH - 1, st));
        sr = Math.max(sl, Math.min(bmpW, sr));
        sb = Math.max(st, Math.min(bmpH, sb));
        return new MappedBounds(new Bounds(sl, st, sr, sb), "SCALED_PROPORTIONAL");
    }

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
        final String failedCondition;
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
            this(verified, primaryMethod, failureReason,
                verified ? FAIL_COND_NONE : FAIL_COND_NO_BLUE_BADGE,
                hasExactMetaTitle, hasAccessibleBadgeLabel, hasBadgeResourceId,
                hasAdjacentUnlabeledBadgeNode, hasVisualBlueBadge, hasVisualAvatarRing,
                hasTrustedRowClickContinuity, candidateDiagnostics);
        }

        IdentityResult(
            boolean verified,
            String primaryMethod,
            String failureReason,
            String failedCondition,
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
            this.failedCondition = failedCondition != null ? failedCondition : "";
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
            || local.equals("verified_tick")
            || local.equals("verification_badge")
            || local.equals("verified_checkmark")
            || local.equals("official_account_badge")
            || local.equals("verified_icon_view")
            || local.equals("header_verified_badge")
            || local.equals("meta_ai_verified_badge")
            || local.equals("meta_ai_badge_view")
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
            // Include the trailing edge of titleBounds to catch Android TextView ImageSpan/compound
            // drawables as well as tight sibling badges immediately right of "Meta AI".
            int trailingLeft = Math.max(
                titleInBitmap.left + Math.round(titleInBitmap.width() * 0.55f),
                titleInBitmap.right - Math.round(th * 0.90f)
            );
            sLeft = Math.max(0, trailingLeft);
            sRight = Math.min(bmpW - 1, titleInBitmap.right + Math.round(th * 3.40f));
            sTop = Math.max(0, titleInBitmap.top - Math.round(th * 0.70f));
            sBottom = Math.min(bmpH - 1, titleInBitmap.bottom + Math.round(th * 0.70f));
            // Badge diameter is typically ~28%-120% of title line height.
            minRadius = Math.max(4, Math.round(th * 0.14f));
            maxRadius = Math.max(minRadius + 2, Math.round(Math.min(bmpW * 0.045f, th * 0.72f)));
        } else {
            sLeft = Math.round(bmpW * 0.24f);
            sRight = Math.min(bmpW - 1, Math.round(bmpW * 0.72f));
            sTop = Math.max(0, Math.round(bmpH * 0.02f));
            sBottom = Math.min(bmpH - 1, Math.round(bmpH * 0.18f));
            minRadius = Math.max(4, Math.round(bmpW * 0.010f));
            maxRadius = Math.max(minRadius + 2, Math.round(bmpW * 0.042f));
        }

        // Cover compact & high-DPI Moto G96 5G badge radii densely (step <= 3px).
        int rStep = Math.max(2, Math.min(3, Math.round((maxRadius - minRadius) / 8f)));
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
        int[] ringColors = new int[20];

        for (int rad : radii) {
            int sampleStep = Math.max(1, Math.min(step, Math.max(1, rad / 3)));
            // Clamp candidate centers strictly against bitmap edges so tight badges immediately
            // adjacent to title.right (or inside trailing ImageSpan) are NEVER skipped!
            int cyStart = Math.max(rad + 2, sTop);
            int cyEnd = Math.min(bmpH - rad - 3, sBottom);
            int cxStart = Math.max(rad + 2, sLeft);
            int cxEnd = Math.min(bmpW - rad - 3, sRight);
            for (int cy = cyStart; cy <= cyEnd; cy += step) {
                for (int cx = cxStart; cx <= cxEnd; cx += step) {
                    // Fast center-region pre-check: allow scalloped petal notches or checkmark tips
                    // on up to 2 of the 4 cardinal points (strict 4-quadrant & rim checks run below).
                    int rimCheck = Math.max(2, Math.round(rad * 0.68f));
                    int quickBlue = 0;
                    if (isVerifiedBadgeBlue(pixels.color(cx + rimCheck, cy))) quickBlue++;
                    if (isVerifiedBadgeBlue(pixels.color(cx - rimCheck, cy))) quickBlue++;
                    if (isVerifiedBadgeBlue(pixels.color(cx, cy + rimCheck))) quickBlue++;
                    if (isVerifiedBadgeBlue(pixels.color(cx, cy - rimCheck))) quickBlue++;
                    if (quickBlue < 2) continue;

                    int blueCount = 0;
                    int innerWhite = 0;
                    int innerTotal = 0;
                    int diskTotal = 0;
                    int edgeBlue = 0;
                    int edgeTotal = 0;
                    int qNE = 0, qNW = 0, qSE = 0, qSW = 0;
                    int innerR = Math.max(2, Math.round(rad * 0.56f));
                    int innerRSq = innerR * innerR;
                    int edgeMinSq = Math.round((rad * 0.64f) * (rad * 0.64f));
                    int outerRing = rad + Math.max(2, Math.round(rad * 0.36f));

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
                                if (isBlue) {
                                    edgeBlue++;
                                    if (dx >= 0 && dy < 0) qNE++;
                                    else if (dx < 0 && dy < 0) qNW++;
                                    else if (dx < 0 && dy >= 0) qSW++;
                                    else qSE++;
                                }
                            }
                            if (distSq <= innerRSq) {
                                innerTotal++;
                                if (isCheckmarkWhite(c)
                                    && isEnclosedByBlue(pixels, bmpW, bmpH, cx + dx, cy + dy, rad)) {
                                    innerWhite++;
                                }
                            }
                        }
                    }

                    if (diskTotal < 9 || edgeTotal < 4) continue;
                    // Scalloped + anti-aliased blue rim guard: require blue in ALL 4 quadrants AND >=60% edge blue,
                    // preventing outside white header background from ever leaking into innerWhite!
                    if (qNE == 0 || qNW == 0 || qSE == 0 || qSW == 0) continue;
                    if (edgeBlue < Math.ceil(edgeTotal * 0.60f)) continue;
                    float blueRatio = blueCount / (float) diskTotal;
                    if (blueRatio < 0.38f) continue;

                    // Measure perimeter background consistency (supports light, dark, AND solid
                    // WhatsApp teal/tinted/Material-You headers while rejecting blue banners & photos!).
                    int ringTotal = 0;
                    int ringLight = 0;
                    int ringDark = 0;
                    int ringBlue = 0;
                    int ringStored = 0;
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
                            if (luma >= 195) ringLight++;
                            else if (luma <= 70) ringDark++;
                            if (ringStored < ringColors.length) {
                                ringColors[ringStored++] = c;
                            }
                        }
                    }
                    if (ringTotal < 10) continue;
                    // Reject large solid blue regions / banners.
                    if (ringBlue > ringTotal * 0.25f) continue;
                    int maxCluster = computeDominantColorClusterCount(ringColors, ringStored);
                    int uniformBg = Math.max(maxCluster, Math.max(ringLight, ringDark));
                    boolean lightBg = ringLight >= ringDark;
                    if (uniformBg == maxCluster && ringLight == 0 && ringDark == 0 && ringStored > 0) {
                        lightBg = luma(ringColors[0]) >= 140;
                    }
                    // Require at least 60% of perimeter to be a uniform solid header color.
                    if (uniformBg < Math.ceil(ringTotal * 0.60f)) continue;

                    if (blueCount > bestBlue) {
                        bestBlue = blueCount;
                        bestWhite = innerWhite;
                        bestRing = uniformBg;
                        bestLight = lightBg;
                    }

                    // Strict interior white checkmark guard: rejects solid blue circles without checkmarks!
                    if (blueRatio > 0.96f || innerWhite < 1 || innerWhite > Math.max(3, innerTotal * 0.72f)) {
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

        String note;
        if (bestFound) {
            note = (anchored ? "ANCHORED_BLUE_BADGE" : "GLOBAL_BLUE_BADGE")
                + (bestLight ? "_LIGHT" : "_DARK");
        } else if (sawSolidBlueNoCheck) {
            note = "REJECTED_SOLID_BLUE_NO_CHECK";
        } else {
            int rawBlue = countRawHeaderBluePixels(pixels, bmpW, bmpH, sLeft, sTop, sRight, sBottom, step);
            note = "NO_BLUE_BADGE_CLUSTER(rawBlue=" + rawBlue
                + ",search=[" + sLeft + "," + sTop + "][" + sRight + "," + sBottom + "])";
        }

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

    private static int computeDominantColorClusterCount(int[] colors, int count) {
        int best = 0;
        for (int i = 0; i < count; i++) {
            int ci = colors[i];
            if (isVerifiedBadgeBlue(ci)) continue;
            int ri = (ci >> 16) & 255;
            int gi = (ci >> 8) & 255;
            int bi = ci & 255;
            int matches = 0;
            for (int j = 0; j < count; j++) {
                int cj = colors[j];
                if (isVerifiedBadgeBlue(cj)) continue;
                int dist = Math.abs(ri - ((cj >> 16) & 255))
                    + Math.abs(gi - ((cj >> 8) & 255))
                    + Math.abs(bi - (cj & 255));
                if (dist <= 55) matches++;
            }
            if (matches > best) best = matches;
        }
        return best;
    }

    static int countRawHeaderBluePixels(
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
                if (isVerifiedBadgeBlue(pixels.color(x, y))) count++;
            }
        }
        return count;
    }

    /**
     * V1551 guard: returns true when a reused screenshot failed badge verification on an exact,
     * conflict-free "Meta AI" header and MUST be retried once with a fresh screenshot immediately
     * before deciding whether to auto-Send or fall back to manual Send handoff.
     */
    static boolean shouldRetryBadgeWithFreshScreenshot(
        String captureNote,
        IdentityResult identity,
        HeaderSignals header
    ) {
        if (identity == null || identity.verified || header == null) return false;
        if (!REASON_BADGE_NOT_VERIFIED.equals(identity.failureReason)) return false;
        if (!header.hasExactMetaTitle || header.hasFakeTitleVariant || header.hasPersonalOrGroupConflict) {
            return false;
        }
        return captureNote != null && (captureNote.startsWith("REUSED_CHAT_BMP") || captureNote.startsWith("REUSED("));
    }

    static boolean isVerifiedBadgeBlue(int argb) {
        int r = (argb >> 16) & 255;
        int g = (argb >> 8) & 255;
        int b = argb & 255;
        // Covers Meta AI / WhatsApp official & Display-P3 blues (#0082FB, #0866FF, #1877F2,
        // #0064E0, #1D9BF0, #0095F6, #138FE9, #0A84FF, #3897F0, #1A73E8, #2B7CE9).
        // Rejects purple avatar rings (r > g+25), WhatsApp teal (#008069, b<135), green, white, gray, dark.
        return b >= 135 && r <= 135 && b > r + 35 && g > r + 10 && b >= g - 15;
    }

    static boolean isCheckmarkWhite(int argb) {
        int r = (argb >> 16) & 255;
        int g = (argb >> 8) & 255;
        int b = argb & 255;
        // Pure/near white checkmark pixels.
        if (r >= 180 && g >= 180 && b >= 180) return true;
        // Anti-aliased thin white checkmark strokes blended onto saturated Meta AI blue (#0082FB/#1D9BF0).
        int lum = (r * 299 + g * 587 + b * 114) / 1000;
        return lum >= 175 && r >= 120 && g >= 175 && b >= 200;
    }

    /**
     * Prevents shifted candidates or scalloped valleys from counting exterior white header
     * background as an interior checkmark: every one of the 8 compass rays from a checkmark
     * pixel must hit verified blue within {@code maxDist} pixels.
     */
    private static boolean isEnclosedByBlue(
        WhatsAppViewerDownloadDetector.Pixels pixels,
        int bmpW,
        int bmpH,
        int px,
        int py,
        int maxDist
    ) {
        final int[][] dirs = {
            {1, 0}, {-1, 0}, {0, 1}, {0, -1},
            {1, 1}, {1, -1}, {-1, 1}, {-1, -1}
        };
        for (int[] dir : dirs) {
            boolean hitBlue = false;
            int ox = dir[0];
            int oy = dir[1];
            for (int d = 1; d <= maxDist; d++) {
                int nx = px + ox * d;
                int ny = py + oy * d;
                if (nx < 0 || ny < 0 || nx >= bmpW || ny >= bmpH) {
                    break;
                }
                if (isVerifiedBadgeBlue(pixels.color(nx, ny))) {
                    hitBlue = true;
                    break;
                }
            }
            if (!hitBlue) return false;
        }
        return true;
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
                FAIL_COND_MISSING_META_TITLE,
                false, header.hasAccessibleBadgeLabel, header.hasBadgeResourceId,
                header.hasAdjacentUnlabeledBadgeNode, scan.blueBadgeFound, scan.avatarRingFound,
                trustedRowClickContinuity, diag);
        }
        if (header.hasFakeTitleVariant || header.hasPersonalOrGroupConflict) {
            String reason = header.hasPersonalOrGroupConflict
                ? REASON_UNVERIFIED_GROUP_OR_PERSONAL
                : REASON_HEADER_CONFLICT;
            String cond = header.hasPersonalOrGroupConflict
                ? FAIL_COND_PERSONAL_OR_GROUP
                : FAIL_COND_FAKE_TITLE;
            return new IdentityResult(false, METHOD_NONE, reason, cond,
                true, header.hasAccessibleBadgeLabel, header.hasBadgeResourceId,
                header.hasAdjacentUnlabeledBadgeNode, scan.blueBadgeFound, scan.avatarRingFound,
                trustedRowClickContinuity, diag);
        }

        // Signal 1: Explicit verified accessibility label.
        if (header.hasAccessibleBadgeLabel) {
            return new IdentityResult(true, METHOD_ACCESSIBILITY_LABEL, REASON_OK, FAIL_COND_NONE,
                true, true, header.hasBadgeResourceId, header.hasAdjacentUnlabeledBadgeNode,
                scan.blueBadgeFound, scan.avatarRingFound, trustedRowClickContinuity, diag);
        }
        // Signal 2: Verified badge resource ID on a compact node beside the header title.
        if (header.hasBadgeResourceId) {
            return new IdentityResult(true, METHOD_ACCESSIBILITY_BADGE_NODE_ID, REASON_OK, FAIL_COND_NONE,
                true, false, true, header.hasAdjacentUnlabeledBadgeNode,
                scan.blueBadgeFound, scan.avatarRingFound, trustedRowClickContinuity, diag);
        }
        // Signal 3: Header-anchored graphical blue verified badge beside exact "Meta AI" title.
        if (scan.blueBadgeFound && scan.anchoredToTitle) {
            return new IdentityResult(true, METHOD_VISUAL_HEADER_BADGE_ANCHORED, REASON_OK, FAIL_COND_NONE,
                true, false, false, header.hasAdjacentUnlabeledBadgeNode,
                true, scan.avatarRingFound, trustedRowClickContinuity, diag);
        }
        // Signal 4: Unanchored global blue badge + Meta AI avatar ring (both required).
        if (scan.blueBadgeFound && scan.avatarRingFound) {
            return new IdentityResult(true, METHOD_VISUAL_HEADER_BADGE_GLOBAL, REASON_OK, FAIL_COND_NONE,
                true, false, false, header.hasAdjacentUnlabeledBadgeNode,
                true, true, trustedRowClickContinuity, diag);
        }
        // Signal 5: Unlabeled graphical badge node right beside "Meta AI" title + independent corroboration.
        if (header.hasAdjacentUnlabeledBadgeNode && (scan.avatarRingFound || trustedRowClickContinuity)) {
            return new IdentityResult(true, METHOD_MULTI_SIGNAL_ADJACENT_NODE, REASON_OK, FAIL_COND_NONE,
                true, false, false, true,
                scan.blueBadgeFound, scan.avatarRingFound, trustedRowClickContinuity, diag);
        }
        // Signal 6: Trusted verified Chats-row click continuity + Meta AI avatar ring in same header.
        if (trustedRowClickContinuity && scan.avatarRingFound) {
            return new IdentityResult(true, METHOD_MULTI_SIGNAL_CONTINUITY, REASON_OK, FAIL_COND_NONE,
                true, false, false, header.hasAdjacentUnlabeledBadgeNode,
                scan.blueBadgeFound, true, true, diag);
        }

        // Determine exact failing condition for fast, actionable diagnostics.
        String failedCond;
        if (scan.rejectedSolidBlueNoCheck) {
            failedCond = FAIL_COND_SOLID_BLUE_NO_CHECK;
        } else if (scan.scanNote != null && (scan.scanNote.startsWith("SCREEN_CAPTURE")
            || scan.scanNote.startsWith("ERROR_") || scan.scanNote.startsWith("HEADER_CHECK")
            || scan.scanNote.startsWith("TIMEOUT") || scan.scanNote.startsWith("NO_BITMAP"))) {
            failedCond = FAIL_COND_SCREEN_CAPTURE;
        } else if (header.hasAdjacentUnlabeledBadgeNode) {
            failedCond = FAIL_COND_UNCORROBORATED_NODE;
        } else {
            failedCond = FAIL_COND_NO_BLUE_BADGE;
        }
        return new IdentityResult(false, METHOD_NONE, REASON_BADGE_NOT_VERIFIED, failedCond,
            true, false, false, header.hasAdjacentUnlabeledBadgeNode,
            scan.blueBadgeFound, scan.avatarRingFound, trustedRowClickContinuity,
            "failCond=" + failedCond + "," + diag);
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
