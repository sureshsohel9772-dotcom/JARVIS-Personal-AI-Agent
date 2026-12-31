package com.jarvis.ai;

import static org.junit.Assert.*;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

/**
 * JARVIS V1547 regression suite verifying root-cause fixes for Moto G96 5G (Android 16)
 * META_AI_BADGE_NOT_VERIFIED and ~40s WAITING_USER stall:
 * - Inset window coordinate-space mapping (no Y-stretching on Android 16 edge-to-edge windows).
 * - Small, scalloped, anti-aliased blue verified badges with thin white checkmarks (light & dark).
 * - Solid blue circles without white checkmarks strictly rejected (SOLID_BLUE_NO_WHITE_CHECK).
 * - Precise failedCondition reporting (SCREEN_CAPTURE_FAILED, UNCORROBORATED_UNLABELED_NODE, etc.).
 * - Safe one-time MANUAL_SEND_HANDOFF strictly blocked for fake titles, personal chats, groups,
 *   duplicates, already-visible bubbles, and quota limits.
 * - Unified HEADER_TOP_FRACTION (0.18f), Scene 55 preservation (54 verified images), Version 1547,
 *   engine V1028, and 15th mandatory CI gate suite.
 *
 * NOTE: Video 1000247586.mp4 was NOT present in this workspace; visual badge tests below use
 * high-fidelity rasterized 1080x2400 scalloped/anti-aliased pixel fixtures — NOT claims of
 * physical-device playback verification.
 */
public class WhatsAppCloneV1547BadgeCoordsAndHandoffTest {

    private static WhatsAppViewerDownloadDetector.Pixels makeScallopedAntiAliasedBadge(
        int w, int h,
        int bgColor,
        int cx, int cy, int baseRadius,
        int badgeBlue,
        boolean drawThinAaCheck,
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
            // 8-petal scalloped WhatsApp/Meta AI verified badge contour.
            double petalR = baseRadius * (0.90 + 0.14 * Math.cos(8.0 * angle));
            if (dist <= petalR + 1.0) {
                if (drawThinAaCheck) {
                    // Thin anti-aliased white checkmark strokes inside the badge core.
                    double sx = dx / baseRadius;
                    double sy = dy / baseRadius;
                    boolean leftLeg = sx >= -0.44 && sx <= -0.06
                        && Math.abs(sy - (0.85 * sx + 0.34)) <= 0.15;
                    boolean rightLeg = sx >= -0.10 && sx <= 0.46
                        && Math.abs(sy - (-1.05 * sx + 0.18)) <= 0.15;
                    if (leftLeg || rightLeg) {
                        // Simulate thin anti-aliased white stroke blended onto saturated blue!
                        return 0xff92cef9; // r=146, g=206, b=249, luma=193
                    }
                }
                if (dist > petalR - 0.8) {
                    // Anti-aliased outer edge pixel blended toward header background.
                    int br = (badgeBlue >> 16) & 255, bg = (badgeBlue >> 8) & 255, bb = badgeBlue & 255;
                    int hr = (bgColor >> 16) & 255, hg = (bgColor >> 8) & 255, hb = bgColor & 255;
                    int r = (br * 3 + hr) / 4;
                    int g = (bg * 3 + hg) / 4;
                    int b = (bb * 3 + hb) / 4;
                    return 0xff000000 | (r << 16) | (g << 8) | b;
                }
                return badgeBlue;
            }
            return bgColor;
        };
    }

    @Test
    public void mapScreenBoundsToBitmapUsesIdentityForInsetAndroid16Windows() {
        // Moto G96 5G / Android 16 inset root window [0,108][1080,2280] inside 1080x2400 screenshot.
        WhatsAppMetaAiIdentityVerifier.MappedBounds inset =
            WhatsAppMetaAiIdentityVerifier.mapScreenBoundsToBitmap(
                240, 180, 440, 246,
                0, 108, 1080, 2280,
                1080, 2400
            );
        assertEquals("IDENTITY_DISPLAY_COORDS", inset.coordMode);
        assertEquals(240, inset.bounds.left);
        assertEquals(180, inset.bounds.top);
        assertEquals(440, inset.bounds.right);
        assertEquals(246, inset.bounds.bottom);

        // Downscaled screenshot (540x1200) must scale proportionally.
        WhatsAppMetaAiIdentityVerifier.MappedBounds scaled =
            WhatsAppMetaAiIdentityVerifier.mapScreenBoundsToBitmap(
                240, 180, 440, 246,
                0, 0, 1080, 2400,
                540, 1200
            );
        assertEquals("SCALED_PROPORTIONAL", scaled.coordMode);
        assertEquals(120, scaled.bounds.left);
        assertEquals(90, scaled.bounds.top);
        assertEquals(220, scaled.bounds.right);
        assertEquals(123, scaled.bounds.bottom);
    }

    @Test
    public void detectsScallopedAntiAliasedSmallBlueBadgeWithThinWhiteCheck() {
        int w = 1080;
        int h = 2400;
        WhatsAppMetaAiIdentityVerifier.Bounds title =
            new WhatsAppMetaAiIdentityVerifier.Bounds(240, 198, 440, 264);
        int[] radii = {16, 20, 24};
        int[] bgs = {0xffffffff, 0xff111b21};
        int[] blues = {0xff0082fb, 0xff1d9bf0, 0xff0095f6};

        WhatsAppMetaAiIdentityVerifier.HeaderSignals hdr =
            new WhatsAppMetaAiIdentityVerifier.HeaderSignals(
                true, false, false, false, false, false,
                title, null, 15, 1, "", ""
            );

        for (int bg : bgs) {
            for (int blue : blues) {
                for (int r : radii) {
                    WhatsAppViewerDownloadDetector.Pixels px = makeScallopedAntiAliasedBadge(
                        w, h, bg, 476, 231, r, blue, true, true, 175, 231, 44
                    );
                    WhatsAppMetaAiIdentityVerifier.BadgeScanResult scan =
                        WhatsAppMetaAiIdentityVerifier.scanHeaderVisuals(px, w, h, title);
                    assertTrue("Expected scalloped AA badge r=" + r
                        + " bg=" + Integer.toHexString(bg)
                        + " blue=" + Integer.toHexString(blue)
                        + " note=" + scan.scanNote,
                        scan.blueBadgeFound);
                    WhatsAppMetaAiIdentityVerifier.IdentityResult res =
                        WhatsAppMetaAiIdentityVerifier.evaluate(hdr, scan, false);
                    assertTrue(res.verified);
                    assertEquals(WhatsAppMetaAiIdentityVerifier.FAIL_COND_NONE, res.failedCondition);
                }
            }
        }
    }

    @Test
    public void stillRejectsScallopedSolidBlueWithoutWhiteCheckmark() {
        int w = 1080;
        int h = 2400;
        WhatsAppMetaAiIdentityVerifier.Bounds title =
            new WhatsAppMetaAiIdentityVerifier.Bounds(240, 198, 440, 264);
        WhatsAppViewerDownloadDetector.Pixels px = makeScallopedAntiAliasedBadge(
            w, h, 0xffffffff, 476, 231, 22, 0xff0082fb, false, false, 0, 0, 0
        );
        WhatsAppMetaAiIdentityVerifier.BadgeScanResult scan =
            WhatsAppMetaAiIdentityVerifier.scanHeaderVisuals(px, w, h, title);
        assertFalse(scan.blueBadgeFound);
        assertTrue(scan.rejectedSolidBlueNoCheck);

        WhatsAppMetaAiIdentityVerifier.HeaderSignals hdr =
            new WhatsAppMetaAiIdentityVerifier.HeaderSignals(
                true, false, false, false, false, false,
                title, null, 12, 0, "", ""
            );
        WhatsAppMetaAiIdentityVerifier.IdentityResult res =
            WhatsAppMetaAiIdentityVerifier.evaluate(hdr, scan, false);
        assertFalse(res.verified);
        assertEquals(WhatsAppMetaAiIdentityVerifier.FAIL_COND_SOLID_BLUE_NO_CHECK, res.failedCondition);
    }

    @Test
    public void reportsExactFailedConditionForCaptureAndSpoofErrors() {
        WhatsAppMetaAiIdentityVerifier.Bounds title =
            new WhatsAppMetaAiIdentityVerifier.Bounds(240, 198, 440, 264);
        WhatsAppMetaAiIdentityVerifier.HeaderSignals cleanMeta =
            new WhatsAppMetaAiIdentityVerifier.HeaderSignals(
                true, false, false, false, false, false,
                title, null, 12, 0, "", ""
            );

        // Screen capture error -> SCREEN_CAPTURE_FAILED.
        WhatsAppMetaAiIdentityVerifier.IdentityResult capFail =
            WhatsAppMetaAiIdentityVerifier.evaluate(
                cleanMeta,
                WhatsAppMetaAiIdentityVerifier.BadgeScanResult.empty("SCREEN_CAPTURE_ERROR_INTERVAL_TIME_SHORT(err=3,12ms)"),
                false
            );
        assertFalse(capFail.verified);
        assertEquals(WhatsAppMetaAiIdentityVerifier.FAIL_COND_SCREEN_CAPTURE, capFail.failedCondition);
        assertTrue(capFail.candidateDiagnostics.contains("failCond=SCREEN_CAPTURE_FAILED"));

        // Uncorroborated unlabeled node -> UNCORROBORATED_UNLABELED_NODE.
        WhatsAppMetaAiIdentityVerifier.HeaderSignals unlabeled =
            new WhatsAppMetaAiIdentityVerifier.HeaderSignals(
                true, false, false, true, false, false,
                title, new WhatsAppMetaAiIdentityVerifier.Bounds(450, 206, 496, 252), 14, 1, "", ""
            );
        WhatsAppMetaAiIdentityVerifier.IdentityResult uncorr =
            WhatsAppMetaAiIdentityVerifier.evaluate(
                unlabeled,
                WhatsAppMetaAiIdentityVerifier.BadgeScanResult.empty("NO_BLUE_BADGE_CLUSTER"),
                false
            );
        assertFalse(uncorr.verified);
        assertEquals(WhatsAppMetaAiIdentityVerifier.FAIL_COND_UNCORROBORATED_NODE, uncorr.failedCondition);

        // Personal/group conflict -> PERSONAL_OR_GROUP_CONFLICT.
        WhatsAppMetaAiIdentityVerifier.HeaderSignals grp =
            new WhatsAppMetaAiIdentityVerifier.HeaderSignals(
                true, false, false, false, true, false,
                title, null, 12, 0, "", "PERSONAL_OR_GROUP_HEADER"
            );
        assertEquals(WhatsAppMetaAiIdentityVerifier.FAIL_COND_PERSONAL_OR_GROUP,
            WhatsAppMetaAiIdentityVerifier.evaluate(grp, null, false).failedCondition);

        // Fake title variant -> FAKE_META_TITLE_VARIANT.
        WhatsAppMetaAiIdentityVerifier.HeaderSignals fake =
            new WhatsAppMetaAiIdentityVerifier.HeaderSignals(
                true, false, false, false, false, true,
                title, null, 12, 0, "", "FAKE_META_TITLE_VARIANT"
            );
        assertEquals(WhatsAppMetaAiIdentityVerifier.FAIL_COND_FAKE_TITLE,
            WhatsAppMetaAiIdentityVerifier.evaluate(fake, null, false).failedCondition);
    }

    @Test
    public void safeManualSendHandoffBlocksSpoofsAndDuplicates() {
        // Allowed strictly when exact Meta AI title has zero conflicts, prompt verified, Send visible, unused.
        assertTrue(WhatsAppCloneSceneAssist.shouldOfferManualSendHandoff(
            WhatsAppMetaAiIdentityVerifier.REASON_BADGE_NOT_VERIFIED,
            true, true, true, false, false
        ));
        // Strictly blocked for personal chats, groups, fake titles, duplicates, missing send, or quota!
        assertFalse(WhatsAppCloneSceneAssist.shouldOfferManualSendHandoff(
            WhatsAppMetaAiIdentityVerifier.REASON_FAKE_OR_NON_META_TITLE,
            true, true, true, false, false
        ));
        assertFalse(WhatsAppCloneSceneAssist.shouldOfferManualSendHandoff(
            WhatsAppMetaAiIdentityVerifier.REASON_UNVERIFIED_GROUP_OR_PERSONAL,
            true, true, true, false, false
        ));
        assertFalse(WhatsAppCloneSceneAssist.shouldOfferManualSendHandoff(
            WhatsAppMetaAiIdentityVerifier.REASON_HEADER_CONFLICT,
            true, true, true, false, false
        ));
        assertFalse(WhatsAppCloneSceneAssist.shouldOfferManualSendHandoff(
            WhatsAppMetaAiIdentityVerifier.REASON_BADGE_NOT_VERIFIED,
            true, true, false, false, false
        ));
        assertFalse(WhatsAppCloneSceneAssist.shouldOfferManualSendHandoff(
            WhatsAppMetaAiIdentityVerifier.REASON_BADGE_NOT_VERIFIED,
            true, true, true, true, false
        ));
        assertFalse(WhatsAppCloneSceneAssist.shouldOfferManualSendHandoff(
            WhatsAppMetaAiIdentityVerifier.REASON_BADGE_NOT_VERIFIED,
            false, true, true, false, false
        ));
        assertFalse(WhatsAppCloneSceneAssist.shouldOfferManualSendHandoff(
            WhatsAppMetaAiIdentityVerifier.REASON_BADGE_NOT_VERIFIED,
            true, false, true, false, false
        ));
        assertFalse(WhatsAppCloneSceneAssist.shouldOfferManualSendHandoff(
            WhatsAppMetaAiIdentityVerifier.REASON_BADGE_NOT_VERIFIED,
            true, true, true, false, true
        ));
    }

    @Test
    public void verifiesUnifiedHeaderFractionScene55PreservationVersion1547AndCiGate() throws Exception {
        assertEquals(0.18f, WhatsAppCloneAccessProbe.HEADER_TOP_FRACTION, 0.0001f);
        assertEquals("MANUAL_SEND_HANDOFF", WhatsAppCloneSceneAssist.STAGE_MANUAL_SEND_HANDOFF);
        assertTrue(WhatsAppMetaAiIdentityVerifier.isVerifiedBadgeResourceId("com.whatsapp:id/header_verified_badge"));
        assertTrue(WhatsAppMetaAiIdentityVerifier.isVerifiedBadgeResourceId("com.whatsapp:id/meta_ai_verified_badge"));

        File root = Files.createTempDirectory("v1547-repo-").toFile();
        try {
            ProjectRepository repo = new ProjectRepository(root);
            String projectId = "v1547_scene55_resume";
            repo.saveProject(projectId, "V1547 Moto G96 Project",
                "Original Hindi voice-over script preserved.", "voice.mp3", "audio/mpeg",
                "voice-bytes-v1547".getBytes(StandardCharsets.UTF_8));
            JSONArray prompts = new JSONArray();
            JSONArray images = new JSONArray();
            for (int i = 1; i <= 132; i++) {
                prompts.put("Create a clean Sample 4 text-free visual illustration for Scene " + i + ".");
                if (i <= 54) {
                    File f = repo.saveArtifactFromStream(projectId, "images", "scene_" + i + ".png",
                        new ByteArrayInputStream(("v1547-scene-" + i).getBytes(StandardCharsets.UTF_8)));
                    images.put(new JSONObject()
                        .put("sceneNumber", i)
                        .put("filePath", f.getAbsolutePath())
                        .put("sha256", ProjectRepository.computeSha256Hex(f)));
                }
            }
            JSONObject artifacts = new JSONObject();
            artifacts.put(MetaAiSourcePolicy.SOURCE_KEY, MetaAiSourcePolicy.WHATSAPP_CLONE);
            artifacts.put(MetaAiSourcePolicy.MODE_KEY, MetaAiSourcePolicy.MODE_AUTO);
            artifacts.put("chatgptImagePrompts", prompts);
            artifacts.put("generatedImages", images);
            artifacts.put("metaAiNextPromptIndex", 54);
            assertTrue(repo.saveWorkflowArtifacts(projectId, artifacts));

            JSONObject loaded = repo.loadWorkflowArtifacts(projectId);
            assertEquals(54, loaded.getJSONArray("generatedImages").length());
            assertEquals(132, loaded.getJSONArray("chatgptImagePrompts").length());
            assertEquals(54, loaded.getInt("metaAiNextPromptIndex"));
        } finally {
            deleteRecursive(root);
        }

        assertEquals(1551, JarvisVersionInfo.DEFAULT_PACKAGE_VERSION_CODE);
        assertEquals("1.0.1551", JarvisVersionInfo.DEFAULT_PACKAGE_VERSION_NAME);
        assertEquals("V1028", JarvisVersionInfo.ENGINE_VERSION);
        assertEquals(1028, JarvisVersionInfo.ENGINE_CODE);

        File gradleFile = new File("build.gradle");
        if (!gradleFile.exists()) gradleFile = new File("app/build.gradle");
        String gradle = new String(Files.readAllBytes(gradleFile.toPath()), StandardCharsets.UTF_8);
        assertTrue(gradle.contains("getOrElse('1551')"));

        File ymlFile = new File("../.github/workflows/android.yml");
        if (!ymlFile.exists()) ymlFile = new File(".github/workflows/android.yml");
        String yml = new String(Files.readAllBytes(ymlFile.toPath()), StandardCharsets.UTF_8);
        assertTrue(yml.contains("WhatsAppCloneV1547BadgeCoordsAndHandoffTest"));
        assertTrue(yml.contains("1551"));
    }

    private static void deleteRecursive(File f) {
        if (f == null || !f.exists()) return;
        File[] children = f.listFiles();
        if (children != null) {
            for (File c : children) deleteRecursive(c);
        }
        //noinspection ResultOfMethodCallIgnored
        f.delete();
    }
}
