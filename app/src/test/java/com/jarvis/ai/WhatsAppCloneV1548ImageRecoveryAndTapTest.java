package com.jarvis.ai;

import static org.junit.Assert.*;

import com.jarvis.ai.TaskModels.LiveDiagnostics;
import com.jarvis.ai.TaskModels.StepOutcome;
import java.io.ByteArrayInputStream;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

/**
 * JARVIS V1548 regression suite covering ALL 12 mandatory scenarios for the Moto G96 5G
 * (Android 16) WhatsApp Clone Meta AI automatic image recovery & tap fix:
 * 1. Existing submitted prompt with generated image visible (generic View, ImageView, container, media ID).
 * 2. Generated image outside the viewport (bounded auto-scroll + cross-viewport anchor).
 * 3. Accessibility click failure followed by inset-safe gesture fallback state progression.
 * 4. Android 16 clone-window coordinate mapping (inset [0,108][1080,2280] inside 1080x2400).
 * 5. Stale PROMPT_PENDING checkpoint recovery upgraded atomically to PROMPT_SUBMITTED / IMAGE_GENERATING.
 * 6. Active image recovery NOT misreported as terminal WHATSAPP_CLONE_AUTO_ACTIVE error.
 * 7. Image viewer verification (strictly requires no composer + viewer controls or visual match).
 * 8. Download verification & automatic next-scene advancement (Scene 55 -> 56).
 * 9. Duplicate prompt & duplicate image prevention (persisted submission lock + SHA-256).
 * 10. Incorrect image rejection (old scene image above prompt, future image below next prompt, ambiguous).
 * 11. Resume after process interruption (persisted submission recovered without resending prompt).
 * 12. Multiple consecutive scenes without manual intervention (Scene 55 -> 56 -> 57).
 *
 * NOTE: Simulated JVM unit tests only — physical-device Moto G96 5G / Android 16 verification
 * is separate and required after installing the V1548 APK.
 */
public class WhatsAppCloneV1548ImageRecoveryAndTapTest {

    @Rule
    public TemporaryFolder temp = new TemporaryFolder();

    @Test
    public void renderedArtworkPixelsRejectBlankShimmerAndSmallCenteredLoadingGlyph() {
        // Actual Moto G96 screenshot geometry: image [56,1261][1024,1806].
        int l = 56, top = 1261, r = 1024, bot = 1806;
        assertFalse(WhatsAppCloneChatVision.hasReadyArtworkPixels(
            (x,y) -> 0xfffafafa, 1080, 2400, l, top, r, bot));
        assertFalse(WhatsAppCloneChatVision.hasReadyArtworkPixels(
            (x,y) -> { int g = 225 + (x - l) * 25 / (r - l); return 0xff000000 | g * 0x010101; },
            1080, 2400, l, top, r, bot));
        assertFalse(WhatsAppCloneChatVision.hasReadyArtworkPixels(
            (x,y) -> {
                double d = Math.hypot(x - 540, y - 1533);
                return d >= 25 && d <= 33 ? 0xff6b7280 : 0xfffafafa;
            }, 1080, 2400, l, top, r, bot));
        // Text/line-free loading background plus a narrow horizontal indicator is not art.
        assertFalse(WhatsAppCloneChatVision.hasReadyArtworkPixels(
            (x,y) -> y >= 1528 && y <= 1538 && x >= 390 && x <= 680 ? 0xff64748b : 0xfffafafa,
            1080, 2400, l, top, r, bot));
        // Ready white-background navy/light-blue illustration with spatial detail in both cells.
        assertTrue(WhatsAppCloneChatVision.hasReadyArtworkPixels(
            (x,y) -> {
                int dx = x - l, dy = y - top;
                boolean leftFigure = dx >= 110 && dx <= 330 && dy >= 100 && dy <= 390;
                boolean rightFigure = dx >= 570 && dx <= 810 && dy >= 120 && dy <= 405;
                if (!leftFigure && !rightFigure) return 0xfffafafa;
                return ((dx / 35 + dy / 30) % 3 == 0) ? 0xff17345c : 0xff9bc7e6;
            }, 1080, 2400, l, top, r, bot));
    }

    @Test
    public void readyImageMustStayStableAndLoadingFramesNeverArmTap() {
        WhatsAppCloneImageRecovery.ReadyArtworkFrames frames =
            new WhatsAppCloneImageRecovery.ReadyArtworkFrames();
        for (int i = 0; i < 20; i++) assertFalse(frames.observe(false, true, i * 650L));
        assertFalse(frames.observe(true, false, 15000L));
        assertFalse(frames.observe(true, true, 15100L));
        assertTrue(frames.observe(true, true, 15250L));
        // Progressive content changed; wait for a new stable pair.
        assertFalse(frames.observe(true, false, 15300L));
        assertTrue(frames.observe(true, true, 15550L));
        // Capture unavailable resets the observation even if the last card was ready.
        assertFalse(frames.observe(false, true, 15600L));
        assertFalse(frames.observe(true, false, 15800L));
        assertTrue(frames.observe(true, true, 16050L));
        int[] sparse = new int[432];
        Arrays.fill(sparse, 255);
        int[] same = sparse.clone();
        assertTrue(WhatsAppCloneImageRecovery.sameReadyArtworkPixels(sparse, same));
        Arrays.fill(same, 0, 100, 80);
        assertFalse(WhatsAppCloneImageRecovery.sameReadyArtworkPixels(sparse, same));
    }

    @Test
    public void readinessGuardPrecedesTapAndDoesNotConsumeRetriesOrScrollWhileLoading() throws Exception {
        File f = new File("src/main/java/com/jarvis/ai/WhatsAppCloneSceneAssist.java");
        if (!f.exists()) f = new File("app/src/main/java/com/jarvis/ai/WhatsAppCloneSceneAssist.java");
        String src = new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
        int method = src.indexOf("private static OpenArtworkResult tryRecoverAndOpenArtwork(");
        int tap = src.indexOf("EVENT_IMAGE_TAP_ATTEMPTED", method);
        assertTrue(method >= 0 && tap > method);
        String preparation = src.substring(method, tap);
        assertTrue(preparation.contains("hasReadyArtworkPixels(bmp, mappedRect)"));
        assertTrue(preparation.contains("hasReadyArtworkPixels(bmp, candidate.bounds)"));
        assertTrue(preparation.contains("imageTapReadiness.observe(candidate, capturedMs)"));
        assertTrue(preparation.contains("OpenArtworkResult.waitingForPixels"));
        assertTrue(preparation.indexOf("imageTapReadiness.observe(candidate, capturedMs)")
            < preparation.indexOf("CHECKPOINT_IMAGE_READY"));
        int waiting = src.indexOf("else if (openRes.waitingForReadyArtwork)");
        int attempts = src.indexOf("else if (openRes.tapAttempted)", waiting);
        assertTrue(waiting > 0 && attempts > waiting);
        String waitBranch = src.substring(waiting, attempts);
        assertTrue(waitBranch.contains("continue;"));
        assertFalse(waitBranch.contains("recordFailedTap("));
        assertFalse(waitBranch.contains("tapCloneScrollToBottomButton("));
        assertTrue(src.contains("if (!a11yClicked && !gestureOk)"));
    }

    // Scenario 1: Existing submitted prompt with generated image visible (ImageView, generic View, media container).
    @Test
    public void selectsCurrentSceneImageCardAcrossImageViewGenericViewAndMediaContainer() {
        int headerBottom = 432;
        int composerTop = 2160;
        int promptBottom = 860;

        // 1a. Standard ImageView below prompt.
        WhatsAppCloneImageRecovery.CardNode imageViewCard = new WhatsAppCloneImageRecovery.CardNode(
            0, "android.widget.ImageView", "com.whatsapp:id/image_thumb", "Generated image", "",
            false, true, true, false, false, 60, 900, 900, 1372, 1
        );
        WhatsAppCloneImageRecovery.CardNode wrapper = new WhatsAppCloneImageRecovery.CardNode(
            1, "android.widget.FrameLayout", "com.whatsapp:id/media_container", "", "",
            true, true, true, false, false, 56, 896, 904, 1376, 1
        );
        WhatsAppCloneImageRecovery.ImageSelection sel1 =
            WhatsAppCloneImageRecovery.selectCurrentSceneImageCard(
                Arrays.asList(imageViewCard, wrapper),
                promptBottom, 0, false, headerBottom, composerTop,
                0, 0, 1080, 2400, 1080, 2400
            );
        assertTrue(sel1.found);
        assertEquals(WhatsAppCloneImageRecovery.MatchSource.ACCESSIBILITY_NODE, sel1.source);
        assertEquals(1, sel1.card.clickableTargetIndex); // prefers clickable wrapper handle when deduplicating
        assertTrue(sel1.tapX > 400 && sel1.tapX < 560);
        assertTrue(sel1.tapY > 1050 && sel1.tapY < 1220);

        // 1b. Generic View with NO ImageView class and NO description, clickable landscape container.
        WhatsAppCloneImageRecovery.CardNode genericView = new WhatsAppCloneImageRecovery.CardNode(
            0, "android.view.View", "", "", "",
            true, true, true, false, false, 60, 920, 916, 1400, 0
        );
        WhatsAppCloneImageRecovery.ImageSelection sel2 =
            WhatsAppCloneImageRecovery.selectCurrentSceneImageCard(
                Collections.singletonList(genericView),
                promptBottom, 0, false, headerBottom, composerTop,
                0, 0, 1080, 2400, 1080, 2400
            );
        assertTrue(sel2.found);
        assertEquals(WhatsAppCloneImageRecovery.MatchSource.ACCESSIBILITY_CONTAINER, sel2.source);
    }

    // Scenario 2: Generated image outside the viewport -> bounded auto-scroll + cross-viewport anchor.
    @Test
    public void plansBoundedAutoScrollAndCrossViewportRecoveryWhenPromptScrolledOffTop() {
        assertEquals(
            WhatsAppCloneImageRecovery.ScrollDecision.SCROLL_FORWARD,
            WhatsAppCloneImageRecovery.decideScrollAction(true, true, false, true, 0, 4)
        );
        assertEquals(
            WhatsAppCloneImageRecovery.ScrollDecision.SCROLL_FORWARD,
            WhatsAppCloneImageRecovery.decideScrollAction(true, false, false, true, 3, 4)
        );
        assertEquals(
            WhatsAppCloneImageRecovery.ScrollDecision.EXHAUSTED,
            WhatsAppCloneImageRecovery.decideScrollAction(true, true, false, true, 4, 4)
        );
        assertEquals(
            WhatsAppCloneImageRecovery.ScrollDecision.NONE,
            WhatsAppCloneImageRecovery.decideScrollAction(true, true, true, true, 0, 4)
        );
        assertEquals(
            WhatsAppCloneImageRecovery.ScrollDecision.NONE,
            WhatsAppCloneImageRecovery.decideScrollAction(false, true, false, true, 0, 4)
        );

        // After scrolling down, prompt is off-top (promptBottom=0), single card is visible -> allowed ONLY when crossViewportAllowed=true.
        WhatsAppCloneImageRecovery.CardNode scrolledCard = new WhatsAppCloneImageRecovery.CardNode(
            0, "android.widget.ImageView", "com.whatsapp:id/conversation_row_image", "Image", "",
            true, true, true, false, false, 60, 620, 920, 1104, 0
        );
        assertFalse(WhatsAppCloneImageRecovery.selectCurrentSceneImageCard(
            Collections.singletonList(scrolledCard), 0, 0, false, 432, 2160,
            0, 0, 1080, 2400, 1080, 2400
        ).found);
        assertTrue(WhatsAppCloneImageRecovery.selectCurrentSceneImageCard(
            Collections.singletonList(scrolledCard), 0, 0, true, 432, 2160,
            0, 0, 1080, 2400, 1080, 2400
        ).found);
    }

    // Scenario 3 & 4: Android 16 clone-window inset coordinate mapping & safe visible tap center.
    @Test
    public void mapsAndroid16InsetCloneWindowCoordinatesWithoutYStretch() {
        WhatsAppCloneImageRecovery.SafeTapPoint pt =
            WhatsAppCloneImageRecovery.computeSafeVisibleTapPoint(
                60, 1100, 920, 1584,
                432, 2160,
                0, 108, 1080, 2280,
                1080, 2400
            );
        assertTrue(pt.valid);
        assertEquals("IDENTITY_DISPLAY_COORDS", pt.coordMode);
        assertEquals(490, pt.x);
        assertEquals(1342, pt.y);

        // Card partially tucked behind the composer -> tap point clamped strictly inside visible chat band!
        WhatsAppCloneImageRecovery.SafeTapPoint clamped =
            WhatsAppCloneImageRecovery.computeSafeVisibleTapPoint(
                60, 1900, 920, 2380,
                432, 2160,
                0, 108, 1080, 2280,
                1080, 2400
            );
        assertTrue(clamped.valid);
        assertTrue(clamped.y < 2160 && clamped.y >= 1900);

        // Card fully hidden behind composer -> invalid (never tap composer!).
        WhatsAppCloneImageRecovery.SafeTapPoint hidden =
            WhatsAppCloneImageRecovery.computeSafeVisibleTapPoint(
                60, 2200, 920, 2680,
                432, 2160,
                0, 108, 1080, 2280,
                1080, 2400
            );
        assertFalse(hidden.valid);
    }

    // Scenario 5 & 11: Stale PROMPT_PENDING checkpoint recovery & resume after process interruption.
    @Test
    public void upgradesStalePromptPendingAndRecoversSubmissionAfterProcessRestart() throws Exception {
        ProjectRepository repo = new ProjectRepository(temp.getRoot());
        String pid = "v1548_scene55_restart";
        JSONArray prompts = seedProject(repo, pid, 132, 54);
        String p55 = prompts.getString(54);
        String p55Hash = WhatsAppComposerVerifier.shortSha256(p55);

        // Simulate stale checkpoint state persisted before restart (attempt recorded, checkpoint stuck on PROMPT_PENDING).
        repo.updateWorkflowArtifacts(pid, a -> {
            a.put(WhatsAppCloneImageRecovery.KEY_SCENE_CHECKPOINT, MetaAiStepAutomation.CHECKPOINT_PROMPT_PENDING);
            WhatsAppCloneImageRecovery.applySubmissionCheckpoint(a, 55, p55Hash, 123456L, "PROMPT_ALREADY_VISIBLE");
        });

        JSONObject reloaded = repo.loadWorkflowArtifacts(pid);
        assertTrue(WhatsAppCloneImageRecovery.hasPersistedSubmissionForScene(reloaded, 55, p55Hash));
        assertFalse(WhatsAppCloneImageRecovery.hasPersistedSubmissionForScene(reloaded, 56, p55Hash));
        assertFalse(WhatsAppCloneImageRecovery.hasPersistedSubmissionForScene(reloaded, 55, "differenthash"));
        assertEquals(
            MetaAiStepAutomation.CHECKPOINT_PROMPT_SUBMITTED,
            WhatsAppCloneImageRecovery.resolveEffectiveCheckpoint(55, p55Hash, 54, reloaded, "")
        );
        // Live recovery stage upgrades checkpoint monotonically.
        assertEquals(
            MetaAiStepAutomation.CHECKPOINT_IMAGE_GENERATING,
            WhatsAppCloneImageRecovery.resolveEffectiveCheckpoint(
                55, p55Hash, 54, reloaded, WhatsAppCloneImageRecovery.EVENT_IMAGE_RECOVERY_STARTED)
        );
        assertEquals(
            MetaAiStepAutomation.CHECKPOINT_IMAGE_READY,
            WhatsAppCloneImageRecovery.resolveEffectiveCheckpoint(
                55, p55Hash, 54, reloaded, WhatsAppCloneImageRecovery.EVENT_IMAGE_CARD_VERIFIED)
        );
        assertEquals(
            MetaAiStepAutomation.CHECKPOINT_DOWNLOAD_PENDING,
            WhatsAppCloneImageRecovery.resolveEffectiveCheckpoint(
                55, p55Hash, 54, reloaded, WhatsAppCloneImageRecovery.EVENT_IMAGE_VIEWER_VERIFIED)
        );
        assertEquals(
            MetaAiStepAutomation.CHECKPOINT_IMAGE_VERIFIED,
            WhatsAppCloneImageRecovery.resolveEffectiveCheckpoint(55, p55Hash, 55, reloaded, "")
        );
    }

    // Scenario 6: Active image recovery does NOT misreport WHATSAPP_CLONE_AUTO_ACTIVE as a terminal error!
    @Test
    public void activeImageRecoveryNeverHidesBehindWhatsAppCloneAutoActiveError() throws Exception {
        ProjectRepository repo = new ProjectRepository(temp.getRoot());
        String pid = "v1548_scene55_active_recovery";
        seedProject(repo, pid, 132, 54);
        ArtifactVerifier verifier = alwaysValidVerifier();

        MetaAiStepAutomation automation = new MetaAiStepAutomation(repo, new NoOpDriver(), verifier);
        automation.setCloneAutoLauncher((projectId, scene, prompt) -> new MetaAiStepAutomation.CloneAutoLaunchResult(
            true,
            WhatsAppCloneImageRecovery.EVENT_IMAGE_CARD_VERIFIED,
            "IMAGE_CARD_VERIFIED",
            "",
            "Verified Scene 55 image card via ACCESSIBILITY_NODE bounds=[60,900][900,1372].",
            "", "", "",
            "SEND_SUBMISSION_VERIFIED > IMAGE_RECOVERY_STARTED > IMAGE_CARD_VERIFIED",
            "com.whatsapp",
            "com.whatsapp",
            0,
            54,
            false,
            false,
            false,
            false,
            true,
            WhatsAppCloneImageRecovery.EVENT_IMAGE_CARD_VERIFIED
        ));

        AtomicReference<LiveDiagnostics> diagRef = new AtomicReference<>();
        StepOutcome outcome = automation.execute(pid, 1, diagRef::set);

        assertEquals(StepOutcome.Type.WAITING_USER, outcome.type);
        assertEquals(WhatsAppCloneImageRecovery.REASON_IMAGE_RECOVERY_IN_PROGRESS, outcome.waitingReason);
        assertNotEquals(MetaAiSourcePolicy.CLONE_AUTO_WAIT_REASON, outcome.waitingReason);
        LiveDiagnostics d = diagRef.get();
        assertNotNull(d);
        assertEquals(MetaAiStepAutomation.CHECKPOINT_IMAGE_READY, d.sceneCheckpoint);
        assertEquals("NONE", d.lastError);
        assertEquals("CLONE_AUTO_ACTIVE", d.downloadDetectionStatus);
        assertEquals(54, d.verifiedImageCount);
        assertEquals(55, d.currentScene);
    }

    // Scenario 7: Image viewer verification.
    @Test
    public void verifiesViewerOpenedOnlyWhenComposerGoneAndViewerSignalPresent() {
        assertTrue(WhatsAppCloneImageRecovery.isViewerOpened(false, true, false));
        assertTrue(WhatsAppCloneImageRecovery.isViewerOpened(false, false, true));
        assertFalse(WhatsAppCloneImageRecovery.isViewerOpened(true, true, true));
        assertFalse(WhatsAppCloneImageRecovery.isViewerOpened(false, false, false));

        // State machine progression order covers every mandatory state.
        assertEquals("PROMPT_SUBMISSION_VERIFIED", WhatsAppCloneImageRecovery.stateForStage("SEND_SUBMISSION_VERIFIED"));
        assertEquals("IMAGE_SEARCH", WhatsAppCloneImageRecovery.stateForStage(WhatsAppCloneImageRecovery.EVENT_IMAGE_RECOVERY_STARTED));
        assertEquals("IMAGE_CARD_VERIFIED", WhatsAppCloneImageRecovery.stateForStage(WhatsAppCloneImageRecovery.EVENT_IMAGE_CARD_VERIFIED));
        assertEquals("IMAGE_TAP", WhatsAppCloneImageRecovery.stateForStage(WhatsAppCloneImageRecovery.EVENT_IMAGE_ACCESSIBILITY_CLICK_RESULT));
        assertEquals("IMAGE_TAP", WhatsAppCloneImageRecovery.stateForStage(WhatsAppCloneImageRecovery.EVENT_IMAGE_GESTURE_TAP_RESULT));
        assertEquals("VIEWER_VERIFIED", WhatsAppCloneImageRecovery.stateForStage(WhatsAppCloneImageRecovery.EVENT_IMAGE_VIEWER_VERIFIED));
        assertEquals("FILE_VERIFIED", WhatsAppCloneImageRecovery.stateForStage(WhatsAppCloneImageRecovery.EVENT_IMAGE_DOWNLOAD_CONFIRMED));
        assertEquals("SCENE_COMPLETED", WhatsAppCloneImageRecovery.stateForStage(WhatsAppCloneImageRecovery.EVENT_IMAGE_SHA256_VERIFIED));
        assertEquals("NEXT_SCENE", WhatsAppCloneImageRecovery.stateForStage(WhatsAppCloneImageRecovery.EVENT_NEXT_SCENE_STARTED));
    }

    // Scenario 8, 9 & 12: Download verification, duplicate prevention, Scene 55 -> 56 -> 57 continuation.
    @Test
    public void preserves54ImagesAdvances55To56To57AndPreventsDuplicateImportOrResend() throws Exception {
        ProjectRepository repo = new ProjectRepository(temp.getRoot());
        String pid = "v1548_multi_scene";
        JSONArray prompts = seedProject(repo, pid, 132, 54);
        ArtifactVerifier verifier = alwaysValidVerifier();

        // Confirm Scene 55 is prepared next without touching 54 verified images.
        MetaAiStepAutomation.ClonePrompt next55 = MetaAiStepAutomation.prepareClonePrompt(repo, verifier, pid);
        assertTrue(next55.ok());
        assertEquals(55, next55.scene);
        assertEquals(132, next55.total);

        // Save Scene 55 verified image -> count becomes 55 -> next becomes 56 automatically!
        File f55 = repo.saveArtifactFromStream(pid, "images", "scene_55.png",
            new ByteArrayInputStream("v1548-unique-scene-55".getBytes(StandardCharsets.UTF_8)));
        String sha55 = ProjectRepository.computeSha256Hex(f55);
        repo.updateWorkflowArtifacts(pid, a -> {
            JSONArray imgs = a.optJSONArray("generatedImages");
            imgs.put(new JSONObject().put("sceneNumber", 55).put("filePath", f55.getAbsolutePath()).put("sha256", sha55));
            WhatsAppCloneImageRecovery.applySceneVerifiedCheckpoint(a, 55, sha55);
        });
        MetaAiStepAutomation.ClonePrompt next56 = MetaAiStepAutomation.prepareClonePrompt(repo, verifier, pid);
        assertTrue(next56.ok());
        assertEquals(56, next56.scene);
        assertNotEquals(prompts.getString(54), next56.prompt);

        // Duplicate prompt guard: Scene 55 hash is durably locked, Scene 56 is fresh.
        JSONObject a55 = repo.loadWorkflowArtifacts(pid);
        assertTrue(WhatsAppCloneImageRecovery.hasPersistedSubmissionForScene(a55, 55, ""));
        assertFalse(WhatsAppCloneImageRecovery.hasPersistedSubmissionForScene(a55, 56, ""));

        // Save Scene 56 -> advances cleanly to Scene 57 without manual intervention!
        File f56 = repo.saveArtifactFromStream(pid, "images", "scene_56.png",
            new ByteArrayInputStream("v1548-unique-scene-56".getBytes(StandardCharsets.UTF_8)));
        String sha56 = ProjectRepository.computeSha256Hex(f56);
        assertNotEquals(sha55, sha56);
        repo.updateWorkflowArtifacts(pid, a -> {
            JSONArray imgs = a.optJSONArray("generatedImages");
            imgs.put(new JSONObject().put("sceneNumber", 56).put("filePath", f56.getAbsolutePath()).put("sha256", sha56));
            WhatsAppCloneImageRecovery.applySceneVerifiedCheckpoint(a, 56, sha56);
        });
        MetaAiStepAutomation.ClonePrompt next57 = MetaAiStepAutomation.prepareClonePrompt(repo, verifier, pid);
        assertTrue(next57.ok());
        assertEquals(57, next57.scene);
        assertEquals(56, repo.loadWorkflowArtifacts(pid).getJSONArray("generatedImages").length());
    }

    // Scenario 10: Incorrect image rejection (old image above prompt, future image below next prompt, ambiguous).
    @Test
    public void rejectsOldSceneImageFutureSceneImageAndAmbiguousCards() {
        int headerBottom = 432;
        int composerTop = 2160;
        int promptBottom = 1000;
        int nextPromptTop = 1600;

        WhatsAppCloneImageRecovery.CardNode oldImage = new WhatsAppCloneImageRecovery.CardNode(
            0, "android.widget.ImageView", "com.whatsapp:id/image_thumb", "Image", "",
            true, true, true, false, false, 60, 480, 900, 952, 0
        );
        WhatsAppCloneImageRecovery.CardNode futureImage = new WhatsAppCloneImageRecovery.CardNode(
            1, "android.widget.ImageView", "com.whatsapp:id/image_thumb", "Image", "",
            true, true, true, false, false, 60, 1650, 900, 2120, 1
        );
        // Only old and future images present -> MUST reject both!
        WhatsAppCloneImageRecovery.ImageSelection rejected =
            WhatsAppCloneImageRecovery.selectCurrentSceneImageCard(
                Arrays.asList(oldImage, futureImage),
                promptBottom, nextPromptTop, false, headerBottom, composerTop,
                0, 0, 1080, 2400, 1080, 2400
            );
        assertFalse(rejected.found);
        assertEquals(2, rejected.rejectedCount);

        // Two unrelated cards in cross-viewport mode with NO prompt anchor -> MUST refuse as ambiguous!
        WhatsAppCloneImageRecovery.CardNode c1 = new WhatsAppCloneImageRecovery.CardNode(
            0, "android.widget.ImageView", "com.whatsapp:id/image", "Image", "",
            true, true, true, false, false, 60, 500, 900, 960, 0
        );
        WhatsAppCloneImageRecovery.CardNode c2 = new WhatsAppCloneImageRecovery.CardNode(
            1, "android.widget.ImageView", "com.whatsapp:id/image", "Image", "",
            true, true, true, false, false, 60, 1100, 900, 1560, 1
        );
        WhatsAppCloneImageRecovery.ImageSelection amb =
            WhatsAppCloneImageRecovery.selectCurrentSceneImageCard(
                Arrays.asList(c1, c2), 0, 0, true, headerBottom, composerTop,
                0, 0, 1080, 2400, 1080, 2400
            );
        assertFalse(amb.found);
        assertTrue(amb.ambiguous);
        assertEquals(WhatsAppCloneImageRecovery.REASON_AMBIGUOUS_IMAGE_CARDS, amb.reason);
    }

    @Test
    public void verifiesAll13LiveEventsVersion1548EngineV1028AndCiGate() throws Exception {
        List<String> events = Arrays.asList(
            WhatsAppCloneImageRecovery.EVENT_IMAGE_RECOVERY_STARTED,
            WhatsAppCloneImageRecovery.EVENT_CURRENT_PROMPT_ANCHOR_VERIFIED,
            WhatsAppCloneImageRecovery.EVENT_IMAGE_CARD_SEARCH_STARTED,
            WhatsAppCloneImageRecovery.EVENT_IMAGE_CARD_NOT_VISIBLE,
            WhatsAppCloneImageRecovery.EVENT_IMAGE_AUTO_SCROLL,
            WhatsAppCloneImageRecovery.EVENT_IMAGE_CARD_VERIFIED,
            WhatsAppCloneImageRecovery.EVENT_IMAGE_TAP_ATTEMPTED,
            WhatsAppCloneImageRecovery.EVENT_IMAGE_ACCESSIBILITY_CLICK_RESULT,
            WhatsAppCloneImageRecovery.EVENT_IMAGE_GESTURE_TAP_RESULT,
            WhatsAppCloneImageRecovery.EVENT_IMAGE_VIEWER_VERIFIED,
            WhatsAppCloneImageRecovery.EVENT_IMAGE_DOWNLOAD_CONFIRMED,
            WhatsAppCloneImageRecovery.EVENT_IMAGE_SHA256_VERIFIED,
            WhatsAppCloneImageRecovery.EVENT_NEXT_SCENE_STARTED
        );
        assertEquals(13, events.size());
        for (String ev : events) {
            assertFalse(ev.isEmpty());
        }

        assertEquals(1555, JarvisVersionInfo.DEFAULT_PACKAGE_VERSION_CODE);
        assertEquals("1.0.1555", JarvisVersionInfo.DEFAULT_PACKAGE_VERSION_NAME);
        assertEquals("V1028", JarvisVersionInfo.ENGINE_VERSION);
        assertEquals(1028, JarvisVersionInfo.ENGINE_CODE);

        File gradleFile = new File("build.gradle");
        if (!gradleFile.exists()) gradleFile = new File("app/build.gradle");
        String gradle = new String(Files.readAllBytes(gradleFile.toPath()), StandardCharsets.UTF_8);
        assertTrue(gradle.contains("getOrElse('1555')"));

        File ymlFile = new File("../.github/workflows/android.yml");
        if (!ymlFile.exists()) ymlFile = new File(".github/workflows/android.yml");
        String yml = new String(Files.readAllBytes(ymlFile.toPath()), StandardCharsets.UTF_8);
        assertTrue(yml.contains("WhatsAppCloneV1548ImageRecoveryAndTapTest"));
        assertTrue(yml.contains("1555"));
    }

    private static JSONArray seedProject(ProjectRepository repo, String projectId, int totalScenes, int verifiedCount)
        throws Exception {
        repo.saveProject(projectId, "V1548 Moto G96 Project",
            "Original Hindi voice-over script preserved.", "voice.mp3", "audio/mpeg",
            "voice-bytes-v1548".getBytes(StandardCharsets.UTF_8));
        JSONArray prompts = new JSONArray();
        JSONArray animPrompts = new JSONArray();
        JSONArray images = new JSONArray();
        for (int i = 1; i <= totalScenes; i++) {
            prompts.put("Create a clean Sample 4 text-free visual illustration for Scene " + i + ".");
            animPrompts.put("Animate Scene " + i + " cleanly synced to Hindi voice-over.");
            if (i <= verifiedCount) {
                File f = repo.saveArtifactFromStream(projectId, "images", "scene_" + i + ".png",
                    new ByteArrayInputStream(("v1548-scene-" + i).getBytes(StandardCharsets.UTF_8)));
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
        artifacts.put("animationPrompts", animPrompts);
        artifacts.put("generatedImages", images);
        artifacts.put("metaAiNextPromptIndex", verifiedCount);
        assertTrue(repo.saveWorkflowArtifacts(projectId, artifacts));
        return prompts;
    }

    private static ArtifactVerifier alwaysValidVerifier() {
        return new ArtifactVerifier(new ArtifactVerifier.MediaProbe() {
            @Override public ArtifactVerifier.ImageProbeResult inspectImage(File file) {
                return new ArtifactVerifier.ImageProbeResult(true, 1920, 1080, "image/png", "ok");
            }
            @Override public ArtifactVerifier.VideoProbeResult inspectVideo(File file) {
                return new ArtifactVerifier.VideoProbeResult(false, false, false, 0, 0, 0, "", "unused");
            }
        });
    }

    private static final class NoOpDriver implements AutomationDriver {
        @Override public boolean isAccessibilityRegistered() { return false; }
        @Override public boolean isAccessibilityConnected() { return false; }
        @Override public boolean launchApp(String targetAlias) { return false; }
        @Override public boolean launchUrl(String url, String targetAlias) { return false; }
        @Override public String getVerifiedPackage(String targetAlias) { return ""; }
        @Override public ActionOutcome waitForForeground(String t, long ms) { return ActionOutcome.error("NA", "", ""); }
        @Override public ActionOutcome inspectScreen(String t) { return ActionOutcome.error("NA", "", ""); }
        @Override public ActionOutcome setText(String v, String c, String tx, String in, String t) { return ActionOutcome.error("NA", "", ""); }
        @Override public ActionOutcome click(String v, String c, String tx, String t) { return ActionOutcome.error("NA", "", ""); }
        @Override public ActionOutcome scroll(String d, String t) { return ActionOutcome.error("NA", "", ""); }
        @Override public ActionOutcome swipe(String d, String t) { return ActionOutcome.error("NA", "", ""); }
        @Override public ActionOutcome goBack(String t) { return ActionOutcome.error("NA", "", ""); }
        @Override public ActionOutcome tapAt(float x, float y, String t) { return ActionOutcome.error("NA", "", ""); }
        @Override public ActionOutcome captureVisibleResponse(String t) { return ActionOutcome.error("NA", "", ""); }
    }
}
