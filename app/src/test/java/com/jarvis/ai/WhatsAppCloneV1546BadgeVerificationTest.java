package com.jarvis.ai;

import static org.junit.Assert.*;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.UUID;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

/**
 * JARVIS V1546 regression suite verifying the real Moto G96 5G (Android 16)
 * META_AI_BADGE_NOT_VERIFIED root-cause fix:
 * - Header-anchored graphical blue verified badge detection (light & dark themes, shifted Y/cutout,
 *   high-DPI scaling, multiple Meta AI blue hues).
 * - Solid blue circle without white checkmark strictly rejected.
 * - Unlabeled/inaccessible graphical badge nodes beside "Meta AI" accepted ONLY with corroboration.
 * - Verified badge resource IDs accepted; unrelated resource IDs rejected.
 * - Fake Meta AI contacts, personal chats, and groups strictly rejected.
 * - Verified Chats-row click continuity TTL & project/package isolation.
 * - Scene 55 already-entered prompt resumed & sent without clearing/reinserting, keyboard open & closed,
 *   duplicate send prevention, and 54 verified images preserved.
 * - Privacy-safe candidate diagnostics, Version 1546 / 1.0.1546, engine V1028, and CI gate.
 */
public class WhatsAppCloneV1546BadgeVerificationTest {

    private static WhatsAppViewerDownloadDetector.Pixels makeBadgeScreen(
        int w, int h,
        int bgColor,
        int badgeCx, int badgeCy, int badgeRadius,
        int badgeBlue,
        boolean drawWhiteCheck,
        boolean drawAvatarRing,
        int avatarCx, int avatarCy, int avatarRadius
    ) {
        return (x, y) -> {
            if (drawAvatarRing) {
                int adx = x - avatarCx;
                int ady = y - avatarCy;
                int ad2 = adx * adx + ady * ady;
                if (ad2 >= (avatarRadius - 6) * (avatarRadius - 6) && ad2 <= avatarRadius * avatarRadius) {
                    return (x < avatarCx) ? 0xffa630f5 : 0xff1d9bf0;
                }
            }
            int dx = x - badgeCx;
            int dy = y - badgeCy;
            if (dx * dx + dy * dy <= badgeRadius * badgeRadius) {
                if (drawWhiteCheck) {
                    int ck = Math.max(2, badgeRadius / 3);
                    if ((Math.abs(dx + ck / 3) <= ck / 2 && Math.abs(dy - ck / 3) <= ck / 2)
                        || (Math.abs(dx - ck / 3) <= ck / 2 && Math.abs(dy + ck / 4) <= ck / 2)
                        || (Math.abs(dx) <= 2 && Math.abs(dy) <= 2)) {
                        return 0xffffffff;
                    }
                }
                return badgeBlue;
            }
            return bgColor;
        };
    }

    @Test
    public void anchoredGraphicalBlueBadgeWorksOnMotoG96ShiftedLightAndDarkHeaders() {
        int w = 1080;
        int h = 2400;
        // Android 16 edge-to-edge cutout shifts toolbar down significantly vs old 360px reference.
        WhatsAppMetaAiIdentityVerifier.Bounds titleBounds =
            new WhatsAppMetaAiIdentityVerifier.Bounds(240, 180, 440, 246);
        int badgeCx = 478;
        int badgeCy = 213;
        int badgeR = 22;
        int[] metaBlues = {0xff0082fb, 0xff1d9bf0, 0xff0095f6, 0xff138fe9, 0xff0a84ff};
        int[] headerBgs = {0xffffffff, 0xff111b21}; // Light & Dark WhatsApp headers.

        WhatsAppMetaAiIdentityVerifier.HeaderSignals header =
            new WhatsAppMetaAiIdentityVerifier.HeaderSignals(
                true, false, false, false, false, false,
                titleBounds, null, 14, 1, "", ""
            );

        for (int bg : headerBgs) {
            for (int blue : metaBlues) {
                WhatsAppViewerDownloadDetector.Pixels screen = makeBadgeScreen(
                    w, h, bg, badgeCx, badgeCy, badgeR, blue,
                    true, true, 175, 213, 42
                );
                WhatsAppMetaAiIdentityVerifier.BadgeScanResult scan =
                    WhatsAppMetaAiIdentityVerifier.scanHeaderVisuals(screen, w, h, titleBounds);
                assertTrue("Expected graphical blue badge for bg=" + Integer.toHexString(bg)
                    + " blue=" + Integer.toHexString(blue) + " diag=" + scan.scanNote,
                    scan.blueBadgeFound);
                assertTrue(scan.anchoredToTitle);
                assertEquals(bg == 0xffffffff, scan.lightHeaderBackground);

                WhatsAppMetaAiIdentityVerifier.IdentityResult verdict =
                    WhatsAppMetaAiIdentityVerifier.evaluate(header, scan, false);
                assertTrue(verdict.verified);
                assertEquals(WhatsAppMetaAiIdentityVerifier.METHOD_VISUAL_HEADER_BADGE_ANCHORED,
                    verdict.primaryMethod);
                assertEquals("", verdict.failureReason);
            }
        }
    }

    @Test
    public void rejectsSolidBlueCircleWithoutWhiteCheckmark() {
        int w = 1080;
        int h = 2400;
        WhatsAppMetaAiIdentityVerifier.Bounds titleBounds =
            new WhatsAppMetaAiIdentityVerifier.Bounds(240, 180, 440, 246);
        WhatsAppViewerDownloadDetector.Pixels screen = makeBadgeScreen(
            w, h, 0xffffffff, 478, 213, 22, 0xff0082fb,
            false, false, 0, 0, 0
        );
        WhatsAppMetaAiIdentityVerifier.BadgeScanResult scan =
            WhatsAppMetaAiIdentityVerifier.scanHeaderVisuals(screen, w, h, titleBounds);
        assertFalse(scan.blueBadgeFound);
        assertTrue(scan.rejectedSolidBlueNoCheck);

        WhatsAppMetaAiIdentityVerifier.HeaderSignals header =
            new WhatsAppMetaAiIdentityVerifier.HeaderSignals(
                true, false, false, false, false, false,
                titleBounds, null, 12, 0, "", ""
            );
        WhatsAppMetaAiIdentityVerifier.IdentityResult verdict =
            WhatsAppMetaAiIdentityVerifier.evaluate(header, scan, false);
        assertFalse(verdict.verified);
        assertEquals(WhatsAppMetaAiIdentityVerifier.REASON_BADGE_NOT_VERIFIED, verdict.failureReason);
        assertTrue(verdict.candidateDiagnostics.contains("solidBlueRejected=true"));
    }

    @Test
    public void acceptsUnlabeledAdjacentBadgeNodeOnlyWithCorroboration() {
        WhatsAppMetaAiIdentityVerifier.Bounds title =
            new WhatsAppMetaAiIdentityVerifier.Bounds(240, 180, 440, 246);
        WhatsAppMetaAiIdentityVerifier.Bounds unlabeledIcon =
            new WhatsAppMetaAiIdentityVerifier.Bounds(452, 190, 500, 238);
        assertTrue(WhatsAppMetaAiIdentityVerifier.isAdjacentUnlabeledBadgeGeometry(title, unlabeledIcon));
        // Too far away or oversized toolbar must be rejected.
        assertFalse(WhatsAppMetaAiIdentityVerifier.isAdjacentUnlabeledBadgeGeometry(
            title, new WhatsAppMetaAiIdentityVerifier.Bounds(820, 190, 868, 238)));
        assertFalse(WhatsAppMetaAiIdentityVerifier.isAdjacentUnlabeledBadgeGeometry(
            title, new WhatsAppMetaAiIdentityVerifier.Bounds(452, 120, 720, 320)));

        WhatsAppMetaAiIdentityVerifier.HeaderSignals headerWithUnlabeledNode =
            new WhatsAppMetaAiIdentityVerifier.HeaderSignals(
                true, false, false, true, false, false,
                title, unlabeledIcon, 16, 1, "", ""
            );

        // Without avatar ring AND without verified row-click continuity -> MUST reject.
        WhatsAppMetaAiIdentityVerifier.IdentityResult uncorroborated =
            WhatsAppMetaAiIdentityVerifier.evaluate(
                headerWithUnlabeledNode,
                WhatsAppMetaAiIdentityVerifier.BadgeScanResult.empty("NO_BITMAP"),
                false
            );
        assertFalse(uncorroborated.verified);
        assertEquals(WhatsAppMetaAiIdentityVerifier.REASON_BADGE_NOT_VERIFIED, uncorroborated.failureReason);

        // With verified Chats-row click continuity -> ACCEPTED.
        WhatsAppMetaAiIdentityVerifier.IdentityResult withContinuity =
            WhatsAppMetaAiIdentityVerifier.evaluate(
                headerWithUnlabeledNode,
                WhatsAppMetaAiIdentityVerifier.BadgeScanResult.empty("NO_BITMAP"),
                true
            );
        assertTrue(withContinuity.verified);
        assertEquals(WhatsAppMetaAiIdentityVerifier.METHOD_MULTI_SIGNAL_ADJACENT_NODE,
            withContinuity.primaryMethod);

        // With Meta AI visual avatar ring (no continuity) -> ACCEPTED.
        WhatsAppViewerDownloadDetector.Pixels avatarOnly = makeBadgeScreen(
            1080, 2400, 0xffffffff, 0, 0, 0, 0xffffffff,
            false, true, 175, 213, 42
        );
        WhatsAppMetaAiIdentityVerifier.BadgeScanResult avatarScan =
            WhatsAppMetaAiIdentityVerifier.scanHeaderVisuals(avatarOnly, 1080, 2400, title);
        assertTrue(avatarScan.avatarRingFound);
        WhatsAppMetaAiIdentityVerifier.IdentityResult withAvatar =
            WhatsAppMetaAiIdentityVerifier.evaluate(headerWithUnlabeledNode, avatarScan, false);
        assertTrue(withAvatar.verified);
        assertEquals(WhatsAppMetaAiIdentityVerifier.METHOD_MULTI_SIGNAL_ADJACENT_NODE,
            withAvatar.primaryMethod);
    }

    @Test
    public void verifiesBadgeResourceIdsAndRejectsUnrelatedIds() {
        assertTrue(WhatsAppMetaAiIdentityVerifier.isVerifiedBadgeResourceId("com.whatsapp:id/verified_badge"));
        assertTrue(WhatsAppMetaAiIdentityVerifier.isVerifiedBadgeResourceId("com.whatsapp:id/meta_ai_badge"));
        assertTrue(WhatsAppMetaAiIdentityVerifier.isVerifiedBadgeResourceId("com.whatsapp:id/blue_tick"));
        assertTrue(WhatsAppMetaAiIdentityVerifier.isVerifiedBadgeResourceId("com.whatsapp:id/verified"));
        assertFalse(WhatsAppMetaAiIdentityVerifier.isVerifiedBadgeResourceId("com.whatsapp:id/unread_badge"));
        assertFalse(WhatsAppMetaAiIdentityVerifier.isVerifiedBadgeResourceId("com.whatsapp:id/security_badge"));
        assertFalse(WhatsAppMetaAiIdentityVerifier.isVerifiedBadgeResourceId("com.whatsapp:id/mute_icon"));
        assertFalse(WhatsAppMetaAiIdentityVerifier.isVerifiedBadgeResourceId("com.whatsapp:id/call_button"));
        assertFalse(WhatsAppMetaAiIdentityVerifier.isVerifiedBadgeResourceId("com.whatsapp:id/avatar"));

        WhatsAppMetaAiIdentityVerifier.HeaderSignals byId =
            new WhatsAppMetaAiIdentityVerifier.HeaderSignals(
                true, false, true, false, false, false,
                new WhatsAppMetaAiIdentityVerifier.Bounds(240, 180, 440, 246),
                new WhatsAppMetaAiIdentityVerifier.Bounds(452, 190, 500, 238),
                12, 0, "com.whatsapp:id/verified_badge", ""
            );
        WhatsAppMetaAiIdentityVerifier.IdentityResult res =
            WhatsAppMetaAiIdentityVerifier.evaluate(byId, null, false);
        assertTrue(res.verified);
        assertEquals(WhatsAppMetaAiIdentityVerifier.METHOD_ACCESSIBILITY_BADGE_NODE_ID, res.primaryMethod);
    }

    @Test
    public void strictlyRejectsFakeMetaAiContactsPersonalChatsAndGroups() {
        WhatsAppMetaAiIdentityVerifier.Bounds title =
            new WhatsAppMetaAiIdentityVerifier.Bounds(240, 180, 440, 246);
        WhatsAppViewerDownloadDetector.Pixels genuineLookalike = makeBadgeScreen(
            1080, 2400, 0xffffffff, 478, 213, 22, 0xff0082fb,
            true, true, 175, 213, 42
        );
        WhatsAppMetaAiIdentityVerifier.BadgeScanResult scan =
            WhatsAppMetaAiIdentityVerifier.scanHeaderVisuals(genuineLookalike, 1080, 2400, title);
        assertTrue(scan.blueBadgeFound);

        // Personal chat ("Rahul") without exact Meta AI title -> REJECTED even with blue badge & continuity.
        WhatsAppMetaAiIdentityVerifier.HeaderSignals personal =
            new WhatsAppMetaAiIdentityVerifier.HeaderSignals(
                false, true, true, true, false, false,
                title, null, 12, 1, "com.whatsapp:id/verified_badge", ""
            );
        assertEquals(WhatsAppMetaAiIdentityVerifier.REASON_FAKE_OR_NON_META_TITLE,
            WhatsAppMetaAiIdentityVerifier.evaluate(personal, scan, true).failureReason);

        // Group chat / phone subtitle -> REJECTED even with exact Meta AI title & badge.
        assertTrue(WhatsAppMetaAiIdentityVerifier.isPersonalOrGroupConflictLabel("+91 98765 43210"));
        assertTrue(WhatsAppMetaAiIdentityVerifier.isPersonalOrGroupConflictLabel("last seen today at 10:15 am"));
        assertTrue(WhatsAppMetaAiIdentityVerifier.isPersonalOrGroupConflictLabel("3 participants"));
        assertTrue(WhatsAppMetaAiIdentityVerifier.isPersonalOrGroupConflictLabel("Tap here for group info"));
        WhatsAppMetaAiIdentityVerifier.HeaderSignals group =
            new WhatsAppMetaAiIdentityVerifier.HeaderSignals(
                true, true, true, true, true, false,
                title, null, 12, 1, "", "PERSONAL_OR_GROUP_HEADER"
            );
        assertEquals(WhatsAppMetaAiIdentityVerifier.REASON_UNVERIFIED_GROUP_OR_PERSONAL,
            WhatsAppMetaAiIdentityVerifier.evaluate(group, scan, true).failureReason);

        // Spoofing title variants -> REJECTED.
        assertTrue(WhatsAppMetaAiIdentityVerifier.isFakeMetaTitleVariant("Meta AI Fan"));
        assertTrue(WhatsAppMetaAiIdentityVerifier.isFakeMetaTitleVariant("Meta AI Official"));
        assertTrue(WhatsAppMetaAiIdentityVerifier.isFakeMetaTitleVariant("Meta AI Group"));
        assertTrue(WhatsAppMetaAiIdentityVerifier.isFakeMetaTitleVariant("Ask Meta AI"));
        assertFalse(WhatsAppMetaAiIdentityVerifier.isFakeMetaTitleVariant("Meta AI"));
        WhatsAppMetaAiIdentityVerifier.HeaderSignals fakeVariant =
            new WhatsAppMetaAiIdentityVerifier.HeaderSignals(
                true, false, false, true, false, true,
                title, null, 12, 1, "", "FAKE_META_TITLE_VARIANT"
            );
        assertEquals(WhatsAppMetaAiIdentityVerifier.REASON_HEADER_CONFLICT,
            WhatsAppMetaAiIdentityVerifier.evaluate(fakeVariant, scan, true).failureReason);
    }

    @Test
    public void verifiesRowClickContinuityExpirationAndPackageIsolation() {
        WhatsAppCloneSceneAssist.clearRowClickContinuity();
        assertFalse(WhatsAppCloneSceneAssist.hasValidRowClickContinuity("proj_55", "com.whatsapp", 10_000L));

        WhatsAppCloneSceneAssist.recordVerifiedRowClick("proj_55", "com.whatsapp", 42, 10_000L, true);
        assertTrue(WhatsAppCloneSceneAssist.hasValidRowClickContinuity("proj_55", "com.whatsapp", 25_000L));
        assertFalse(WhatsAppCloneSceneAssist.hasValidRowClickContinuity("proj_other", "com.whatsapp", 25_000L));
        assertFalse(WhatsAppCloneSceneAssist.hasValidRowClickContinuity("proj_55", "com.facebook.stella", 25_000L));
        assertFalse(WhatsAppCloneSceneAssist.hasValidRowClickContinuity("proj_55", "com.whatsapp",
            10_000L + WhatsAppMetaAiIdentityVerifier.CONTINUITY_TTL_MS + 1L));

        WhatsAppCloneSceneAssist.clearRowClickContinuity();
        assertFalse(WhatsAppCloneSceneAssist.hasValidRowClickContinuity("proj_55", "com.whatsapp", 12_000L));
    }

    @Test
    public void resumesScene55DraftWithoutClearingKeyboardOpenClosedSendAndPreventsDuplicates() throws Exception {
        // Scene 55 prompt already sitting in composer (filled=false, hasExactPendingDraft=true).
        assertTrue(WhatsAppCloneSceneAssist.shouldAutoSendWithVerifiedTarget(
            false, true, true, true, true, false, false, true
        ));
        // Duplicate send strictly blocked if already attempted or already visible.
        assertFalse(WhatsAppCloneSceneAssist.shouldAutoSendWithVerifiedTarget(
            false, true, true, true, true, false, false, false
        ));
        assertFalse(WhatsAppCloneSceneAssist.shouldAutoSendWithVerifiedTarget(
            true, true, true, true, true, false, true, true
        ));
        // Keyboard-open Send (Moto G96 5G 1080x2400).
        assertTrue(WhatsAppCloneChatNavigator.isSafeKeyboardOpenComposerAndSend(
            930, 1280, 1055, 1405, 48, 1250, 910, 1420, 0, 0, 1080, 2400
        ));
        // Keyboard-closed Send (bottom of screen).
        assertTrue(WhatsAppCloneChatNavigator.isSafeKeyboardOpenComposerAndSend(
            930, 2140, 1055, 2265, 48, 2110, 910, 2280, 0, 0, 1080, 2400
        ));

        // Preserve all 54 verified images and Scene 55/132 checkpoint.
        File root = Files.createTempDirectory("v1546-repo-").toFile();
        try {
            ProjectRepository repo = new ProjectRepository(root);
            String projectId = "v1546_scene55_resume";
            repo.saveProject(projectId, "V1546 Moto G96 Project",
                "Original Hindi voice-over script preserved.", "voice.mp3", "audio/mpeg",
                "voice-bytes-v1546".getBytes(StandardCharsets.UTF_8));
            JSONArray prompts = new JSONArray();
            JSONArray images = new JSONArray();
            for (int i = 1; i <= 132; i++) {
                prompts.put("Create a clean cinematic text-free visual illustration for Scene " + i + ".");
                if (i <= 54) {
                    File f = repo.saveArtifactFromStream(projectId, "images", "scene_" + i + ".png",
                        new ByteArrayInputStream(("v1546-scene-" + i).getBytes(StandardCharsets.UTF_8)));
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
            assertTrue(MetaAiSourcePolicy.isClone(loaded));
        } finally {
            deleteRecursive(root);
        }
    }

    @Test
    public void verifiesPrivacySafeDiagnosticsVersion1546AndCiGate() throws Exception {
        WhatsAppMetaAiIdentityVerifier.HeaderSignals hdr =
            new WhatsAppMetaAiIdentityVerifier.HeaderSignals(
                true, false, false, true, false, false,
                new WhatsAppMetaAiIdentityVerifier.Bounds(240, 180, 440, 246),
                new WhatsAppMetaAiIdentityVerifier.Bounds(452, 190, 500, 238),
                12, 1, "", ""
            );
        WhatsAppMetaAiIdentityVerifier.IdentityResult result =
            WhatsAppMetaAiIdentityVerifier.evaluate(hdr, null, false);
        String d = result.candidateDiagnostics;
        assertTrue(d.contains("exactMeta=true"));
        assertTrue(d.contains("adjacentGraphic=true"));
        assertTrue(d.contains("visualBadge=false"));
        assertTrue(d.contains("anchored=false"));
        assertTrue(d.contains("bluePx=0"));
        assertTrue(d.contains("whitePx=0"));
        assertTrue(d.contains("ringPx=0"));
        assertTrue(d.contains("lightHdr=true"));
        assertTrue(d.contains("avatarRing=false"));
        assertTrue(d.contains("rowContinuity=false"));
        assertFalse(d.contains("secret"));
        assertFalse(d.contains("Rahul"));

        assertEquals(1547, JarvisVersionInfo.DEFAULT_PACKAGE_VERSION_CODE);
        assertEquals("1.0.1547", JarvisVersionInfo.DEFAULT_PACKAGE_VERSION_NAME);
        assertEquals("V1028", JarvisVersionInfo.ENGINE_VERSION);
        assertEquals(1028, JarvisVersionInfo.ENGINE_CODE);

        File gradleFile = new File("build.gradle");
        if (!gradleFile.exists()) gradleFile = new File("app/build.gradle");
        String gradle = new String(Files.readAllBytes(gradleFile.toPath()), StandardCharsets.UTF_8);
        assertTrue(gradle.contains("getOrElse('1547')"));

        File ymlFile = new File("../.github/workflows/android.yml");
        if (!ymlFile.exists()) ymlFile = new File(".github/workflows/android.yml");
        String yml = new String(Files.readAllBytes(ymlFile.toPath()), StandardCharsets.UTF_8);
        assertTrue(yml.contains("WhatsAppCloneV1546BadgeVerificationTest"));
        assertTrue(yml.contains("1547"));
    }

    private static File locateRepoFile(String relative) {
        File direct = new File(relative);
        if (direct.exists()) return direct;
        File parent = new File("..", relative);
        if (parent.exists()) return parent;
        fail("Unable to locate repo file: " + relative);
        return direct;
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
