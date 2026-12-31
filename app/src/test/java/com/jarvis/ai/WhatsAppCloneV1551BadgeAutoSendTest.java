package com.jarvis.ai;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

/**
 * JARVIS V1551 regression tests for the confirmed Moto G96 5G (Android 16) Scene 56/132
 * automatic Send blocker:
 *
 *   titleBounds=[250,132][444,190], Send=[937,2147][1057,2267], bmp=1080x2400,
 *   capture=REUSED_CHAT_BMP(1080x2400), bluePx=0, whitePx=0, ringPx=0,
 *   scanNote=NO_BLUE_BADGE_CLUSTER, error=META_AI_BADGE_NOT_VERIFIED_MANUAL_SEND_READY.
 *
 * Covers tight-adjacent & trailing-span badges, teal/tinted/light/dark solid headers,
 * Display-P3 Meta blues, reused-vs-fresh screenshot retry, fake badge/chat rejection,
 * auto-send eligibility, V1550 strict save-sequence preservation, 55 verified images +
 * 132 prompts + Scene 56 preservation, and V1551 / V1028 / CI gate verification.
 */
public class WhatsAppCloneV1551BadgeAutoSendTest {

    private static final String VALID_SHA =
        "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef";

    private static WhatsAppViewerDownloadDetector.Pixels makeBadgeFixture(
        int w, int h,
        int bgColor,
        int cx, int cy, int baseRadius,
        int badgeBlue,
        boolean drawCheck,
        boolean drawAvatarRing,
        int avatarCx, int avatarCy, int avatarR
    ) {
        return (x, y) -> {
            if (drawAvatarRing) {
                int adx = x - avatarCx;
                int ady = y - avatarCy;
                int ad2 = adx * adx + ady * ady;
                if (ad2 >= (avatarR - 7) * (avatarR - 7) && ad2 <= avatarR * avatarR) {
                    return (x < avatarCx) ? 0xff9b2ef5 : 0xff0082fb;
                }
            }
            double dx = x - cx;
            double dy = y - cy;
            double dist = Math.hypot(dx, dy);
            double angle = Math.atan2(dy, dx);
            double petalR = baseRadius * (0.90 + 0.14 * Math.cos(8.0 * angle));
            if (dist <= petalR + 0.8) {
                if (drawCheck) {
                    double sx = dx / baseRadius;
                    double sy = dy / baseRadius;
                    boolean leftLeg = sx >= -0.44 && sx <= -0.06
                        && Math.abs(sy - (0.85 * sx + 0.34)) <= 0.16;
                    boolean rightLeg = sx >= -0.10 && sx <= 0.46
                        && Math.abs(sy - (-1.05 * sx + 0.18)) <= 0.16;
                    if (leftLeg || rightLeg) {
                        return 0xffffffff;
                    }
                }
                return badgeBlue;
            }
            return bgColor;
        };
    }

    @Test
    public void detectsTightAdjacentAndTrailingSpanBadgesForRealMotoG96TitleBounds() {
        int w = 1080;
        int h = 2400;
        // Exact real-device Moto G96 5G Android 16 bounds from Scene 56/132 diagnostic log.
        WhatsAppMetaAiIdentityVerifier.Bounds title =
            new WhatsAppMetaAiIdentityVerifier.Bounds(250, 132, 444, 190);
        WhatsAppMetaAiIdentityVerifier.HeaderSignals hdr =
            new WhatsAppMetaAiIdentityVerifier.HeaderSignals(
                true, false, false, false, false, false,
                title, null, 16, 1, "", ""
            );

        // 1) Tightly adjacent badge right next to title.right=444 (cx=466, r=20..24) — previously
        //    clipped by sLeft + pad = 435 + 36 = 471!
        int[] centersX = {422, 456, 466, 476, 492};
        int[] radii = {16, 20, 24};
        for (int cx : centersX) {
            for (int r : radii) {
                WhatsAppViewerDownloadDetector.Pixels px = makeBadgeFixture(
                    w, h, 0xffffffff, cx, 161, r, 0xff0082fb, true, true, 175, 161, 44
                );
                WhatsAppMetaAiIdentityVerifier.BadgeScanResult scan =
                    WhatsAppMetaAiIdentityVerifier.scanHeaderVisuals(px, w, h, title);
                assertTrue("Expected badge detected at cx=" + cx + " r=" + r + " note=" + scan.scanNote,
                    scan.blueBadgeFound);
                assertTrue(scan.anchoredToTitle);
                WhatsAppMetaAiIdentityVerifier.IdentityResult res =
                    WhatsAppMetaAiIdentityVerifier.evaluate(hdr, scan, false);
                assertTrue("Identity must verify for cx=" + cx + " r=" + r, res.verified);
                assertEquals(WhatsAppMetaAiIdentityVerifier.METHOD_VISUAL_HEADER_BADGE_ANCHORED, res.primaryMethod);
            }
        }
    }

    @Test
    public void detectsVerifiedBadgeAcrossTealTintedLightDarkAndDisplayP3BlueHeaders() {
        int w = 1080;
        int h = 2400;
        WhatsAppMetaAiIdentityVerifier.Bounds title =
            new WhatsAppMetaAiIdentityVerifier.Bounds(250, 132, 444, 190);
        WhatsAppMetaAiIdentityVerifier.HeaderSignals hdr =
            new WhatsAppMetaAiIdentityVerifier.HeaderSignals(
                true, false, false, false, false, false,
                title, null, 15, 0, "", ""
            );

        // Classic WhatsApp teal (#008069, luma=87) previously failed both luma>=195 and luma<=70!
        int[] headerBgs = {0xffffffff, 0xffe8eef5, 0xff008069, 0xff075e54, 0xff111b21, 0xff202c33};
        int[] metaBlues = {0xff0082fb, 0xff0866ff, 0xff1877f2, 0xff0064e0, 0xff1d9bf0, 0xff5098ee};
        for (int bg : headerBgs) {
            for (int blue : metaBlues) {
                WhatsAppViewerDownloadDetector.Pixels px = makeBadgeFixture(
                    w, h, bg, 468, 161, 20, blue, true, false, 0, 0, 0
                );
                WhatsAppMetaAiIdentityVerifier.BadgeScanResult scan =
                    WhatsAppMetaAiIdentityVerifier.scanHeaderVisuals(px, w, h, title);
                assertTrue("Expected badge on bg=" + Integer.toHexString(bg)
                    + " blue=" + Integer.toHexString(blue) + " note=" + scan.scanNote,
                    scan.blueBadgeFound);
                WhatsAppMetaAiIdentityVerifier.IdentityResult res =
                    WhatsAppMetaAiIdentityVerifier.evaluate(hdr, scan, false);
                assertTrue(res.verified);
                assertEquals(WhatsAppMetaAiIdentityVerifier.FAIL_COND_NONE, res.failedCondition);
            }
        }
    }

    @Test
    public void reusedScreenshotFailureTriggersFreshRetryOnlyForCleanMetaAiHeader() {
        WhatsAppMetaAiIdentityVerifier.Bounds title =
            new WhatsAppMetaAiIdentityVerifier.Bounds(250, 132, 444, 190);
        WhatsAppMetaAiIdentityVerifier.HeaderSignals cleanMeta =
            new WhatsAppMetaAiIdentityVerifier.HeaderSignals(
                true, false, false, false, false, false,
                title, null, 14, 0, "", ""
            );
        WhatsAppMetaAiIdentityVerifier.BadgeScanResult emptyScan =
            WhatsAppMetaAiIdentityVerifier.scanHeaderVisuals((x, y) -> 0xffffffff, 1080, 2400, title);
        assertFalse(emptyScan.blueBadgeFound);
        assertTrue(emptyScan.scanNote.startsWith("NO_BLUE_BADGE_CLUSTER(rawBlue=0,search=["));

        WhatsAppMetaAiIdentityVerifier.IdentityResult failedReused =
            WhatsAppMetaAiIdentityVerifier.evaluate(cleanMeta, emptyScan, false);
        assertFalse(failedReused.verified);
        assertEquals(WhatsAppMetaAiIdentityVerifier.REASON_BADGE_NOT_VERIFIED, failedReused.failureReason);

        // Must retry with fresh screenshot when reused capture failed on a clean Meta AI header.
        assertTrue(WhatsAppMetaAiIdentityVerifier.shouldRetryBadgeWithFreshScreenshot(
            "REUSED_CHAT_BMP(1080x2400)", failedReused, cleanMeta));
        assertTrue(WhatsAppMetaAiIdentityVerifier.shouldRetryBadgeWithFreshScreenshot(
            "REUSED(1080x2400)", failedReused, cleanMeta));

        // Must NOT loop when capture was already fresh.
        assertFalse(WhatsAppMetaAiIdentityVerifier.shouldRetryBadgeWithFreshScreenshot(
            "FRESH_POST_READBACK(OK(1080x2400,48ms))", failedReused, cleanMeta));
        assertFalse(WhatsAppMetaAiIdentityVerifier.shouldRetryBadgeWithFreshScreenshot(
            "OK(1080x2400,48ms)", failedReused, cleanMeta));

        // Must NOT retry when header has a personal/group conflict or fake title!
        WhatsAppMetaAiIdentityVerifier.HeaderSignals conflict =
            new WhatsAppMetaAiIdentityVerifier.HeaderSignals(
                true, false, false, false, true, false,
                title, null, 14, 0, "", "PERSONAL_OR_GROUP_HEADER"
            );
        assertFalse(WhatsAppMetaAiIdentityVerifier.shouldRetryBadgeWithFreshScreenshot(
            "REUSED_CHAT_BMP(1080x2400)", failedReused, conflict));
        WhatsAppMetaAiIdentityVerifier.HeaderSignals fake =
            new WhatsAppMetaAiIdentityVerifier.HeaderSignals(
                true, false, false, false, false, true,
                title, null, 14, 0, "", "FAKE_META_TITLE_VARIANT"
            );
        assertFalse(WhatsAppMetaAiIdentityVerifier.shouldRetryBadgeWithFreshScreenshot(
            "REUSED_CHAT_BMP(1080x2400)", failedReused, fake));

        // Simulates stale reused screenshot returning NO_BLUE_BADGE_CLUSTER followed by a fresh
        // screenshot where the real blue badge is visible — verifies recovery succeeds!
        WhatsAppViewerDownloadDetector.Pixels freshWithBadge = makeBadgeFixture(
            1080, 2400, 0xffffffff, 468, 161, 20, 0xff0082fb, true, true, 175, 161, 44
        );
        WhatsAppMetaAiIdentityVerifier.BadgeScanResult freshScan =
            WhatsAppMetaAiIdentityVerifier.scanHeaderVisuals(freshWithBadge, 1080, 2400, title);
        assertTrue(freshScan.blueBadgeFound);
        WhatsAppMetaAiIdentityVerifier.IdentityResult freshVerdict =
            WhatsAppMetaAiIdentityVerifier.evaluate(cleanMeta, freshScan, false);
        assertTrue(freshVerdict.verified);
    }

    @Test
    public void strictlyRejectsFakeBadgesBannersNoisyBackgroundsAndNonBlueColors() {
        int w = 1080;
        int h = 2400;
        WhatsAppMetaAiIdentityVerifier.Bounds title =
            new WhatsAppMetaAiIdentityVerifier.Bounds(250, 132, 444, 190);
        WhatsAppMetaAiIdentityVerifier.HeaderSignals cleanMeta =
            new WhatsAppMetaAiIdentityVerifier.HeaderSignals(
                true, false, false, false, false, false,
                title, null, 14, 0, "", ""
            );

        // 1) Solid blue circle with NO white checkmark MUST be rejected.
        WhatsAppViewerDownloadDetector.Pixels solidBlue = makeBadgeFixture(
            w, h, 0xffffffff, 468, 161, 20, 0xff0082fb, false, false, 0, 0, 0
        );
        WhatsAppMetaAiIdentityVerifier.BadgeScanResult solidScan =
            WhatsAppMetaAiIdentityVerifier.scanHeaderVisuals(solidBlue, w, h, title);
        assertFalse(solidScan.blueBadgeFound);
        assertTrue(solidScan.rejectedSolidBlueNoCheck);
        assertEquals(WhatsAppMetaAiIdentityVerifier.FAIL_COND_SOLID_BLUE_NO_CHECK,
            WhatsAppMetaAiIdentityVerifier.evaluate(cleanMeta, solidScan, false).failedCondition);

        // 2) Huge solid blue banner with white dot inside MUST be rejected by perimeter ringBlue guard.
        WhatsAppViewerDownloadDetector.Pixels blueBanner = (x, y) ->
            (Math.abs(x - 468) <= 3 && Math.abs(y - 161) <= 3) ? 0xffffffff : 0xff0082fb;
        assertFalse(WhatsAppMetaAiIdentityVerifier.scanHeaderVisuals(blueBanner, w, h, title).blueBadgeFound);

        // 3) Chaotic multi-color photo background surrounding a blue badge MUST be rejected.
        WhatsAppViewerDownloadDetector.Pixels noisyBg = (x, y) -> {
            double dist = Math.hypot(x - 468, y - 161);
            if (dist <= 20) {
                return (Math.abs(x - 468) <= 3 && Math.abs(y - 161) <= 3) ? 0xffffffff : 0xff0082fb;
            }
            int r = (x * 73 + y * 37) & 255;
            int g = (x * 19 + y * 101) & 255;
            int b = (x * 53 + y * 29) & 127;
            return 0xff000000 | (r << 16) | (g << 8) | b;
        };
        assertFalse(WhatsAppMetaAiIdentityVerifier.scanHeaderVisuals(noisyBg, w, h, title).blueBadgeFound);

        // 4) Non-blue official colors (WhatsApp teal, Send green, purple avatar ring) MUST NOT pass isVerifiedBadgeBlue.
        assertFalse(WhatsAppMetaAiIdentityVerifier.isVerifiedBadgeBlue(0xff008069));
        assertFalse(WhatsAppMetaAiIdentityVerifier.isVerifiedBadgeBlue(0xff25d366));
        assertFalse(WhatsAppMetaAiIdentityVerifier.isVerifiedBadgeBlue(0xff00a884));
        assertFalse(WhatsAppMetaAiIdentityVerifier.isVerifiedBadgeBlue(0xffa630f5));
        assertFalse(WhatsAppMetaAiIdentityVerifier.isVerifiedBadgeBlue(0xffffffff));
        assertFalse(WhatsAppMetaAiIdentityVerifier.isVerifiedBadgeBlue(0xff111b21));
    }

    @Test
    public void autoSendAllowedAfterBadgeVerifiedAndScene56PreservesV1550StrictSequence() throws Exception {
        // Exact 3743-char prompt, verified badge, Send visible at [937,2147][1057,2267], no prior attempt.
        assertTrue(WhatsAppCloneSceneAssist.shouldAutoSendWithVerifiedTarget(
            false, true, true, true, true, false, false, true));
        // Still blocks duplicate send when already attempted or already outgoing.
        assertFalse(WhatsAppCloneSceneAssist.shouldAutoSendWithVerifiedTarget(
            false, true, true, true, true, false, false, false));
        assertFalse(WhatsAppCloneSceneAssist.shouldAutoSendWithVerifiedTarget(
            true, true, true, true, true, false, true, true));

        // Verify Scene 56 with 55 verified images + 132 image/animation prompts + V1550 strict gate.
        JSONObject artifacts = new JSONObject();
        JSONArray images = new JSONArray();
        JSONArray imgPrompts = new JSONArray();
        JSONArray animPrompts = new JSONArray();
        for (int i = 1; i <= 132; i++) {
            if (i <= 55) {
                images.put(new JSONObject()
                    .put("sceneNumber", i)
                    .put("filePath", "/storage/emulated/0/JARVIS/images/scene_" + i + ".jpg")
                    .put("sha256", VALID_SHA));
            }
            imgPrompts.put("Scene " + i + " cinematic landscape prompt.");
            animPrompts.put("Scene " + i + " subtle dolly motion.");
        }
        artifacts.put("generatedImages", images);
        artifacts.put("imagePrompts", imgPrompts);
        artifacts.put("animationPrompts", animPrompts);
        artifacts.put("currentScene", 56);
        assertEquals(55, artifacts.getJSONArray("generatedImages").length());
        assertEquals(132, artifacts.getJSONArray("imagePrompts").length());
        assertEquals(132, artifacts.getJSONArray("animationPrompts").length());
        assertTrue(WhatsAppCloneImageRecovery.canFillOrSendScenePrompt(56, 55, true, true, false, false).allowed);
        assertFalse(WhatsAppCloneImageRecovery.canFillOrSendScenePrompt(57, 55, true, true, false, false).allowed);

        // Version 1551 & engine V1028 & hardened CI gate checks.
        assertEquals("V1028", JarvisVersionInfo.ENGINE_VERSION);
        assertEquals(1028, JarvisVersionInfo.ENGINE_CODE);
        assertEquals(1555, JarvisVersionInfo.DEFAULT_PACKAGE_VERSION_CODE);
        assertEquals("1.0.1555", JarvisVersionInfo.DEFAULT_PACKAGE_VERSION_NAME);

        File gradleFile = new File("build.gradle");
        if (!gradleFile.exists()) gradleFile = new File("app/build.gradle");
        String gradle = new String(Files.readAllBytes(gradleFile.toPath()), StandardCharsets.UTF_8);
        assertTrue(gradle.contains("getOrElse('1555')"));

        File ymlFile = new File("../.github/workflows/android.yml");
        if (!ymlFile.exists()) ymlFile = new File(".github/workflows/android.yml");
        String yml = new String(Files.readAllBytes(ymlFile.toPath()), StandardCharsets.UTF_8);
        assertTrue(yml.contains("1555"));
        assertTrue(yml.contains("WhatsAppCloneV1551BadgeAutoSendTest"));
        assertTrue(yml.contains("JARVIS_EXPECTED_DEBUG_SIGNER_SHA256"));
        assertTrue(yml.contains("RESTORED_KEY_SHA256"));
    }
}
