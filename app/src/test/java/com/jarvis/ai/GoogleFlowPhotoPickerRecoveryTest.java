package com.jarvis.ai;

import com.jarvis.ai.ArtifactVerifier.ImageProbeResult;
import com.jarvis.ai.ArtifactVerifier.VideoProbeResult;
import com.jarvis.ai.AutomationDriver.ActionOutcome;
import com.jarvis.ai.AutomationDriver.UiElementInfo;
import com.jarvis.ai.FlowPickerVisualMatcher.CandidateThumbnail;
import com.jarvis.ai.FlowPickerVisualMatcher.ImageSignature;
import com.jarvis.ai.FlowPickerVisualMatcher.MatchResult;
import com.jarvis.ai.GoogleFlowClipImportService.ImportResult;
import com.jarvis.ai.GoogleFlowImageHandoff.ImageFormat;
import com.jarvis.ai.GoogleFlowImageHandoff.PublishResult;
import com.jarvis.ai.MediaPermissionHelper.MediaPermissionController;
import com.jarvis.ai.MediaPermissionHelper.PermissionStatus;
import com.jarvis.ai.ProjectRepository.ProjectResult;
import com.jarvis.ai.TaskModels.LiveDiagnostics;
import com.jarvis.ai.TaskModels.StepOutcome;
import com.jarvis.ai.UiCheckHelper.PickerTab;
import com.jarvis.ai.UiCheckHelper.SceneImageMatchResult;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import static org.junit.Assert.*;

/**
 * Comprehensive JVM regression suite for Android 16 Google Photo Picker automatic scene image
 * identification, MediaStore staging verification/reuse, duplicate node deduplication,
 * multi-strategy navigation (Collections, Browse/DocumentsUI, Search, Visual), wrong attachment
 * removal/retry, Resume checkpoints, and 4-scene continuation without touching Flow duration.
 */
public class GoogleFlowPhotoPickerRecoveryTest {

    @Rule
    public TemporaryFolder tempFolder = new TemporaryFolder();

    private static UiElementInfo el(
        String viewId, String className, String contentDesc, String text,
        boolean clickable, boolean editable, boolean scrollable, boolean enabled,
        int left, int top, int right, int bottom
    ) {
        return new UiElementInfo(
            viewId, className, contentDesc, text, "",
            clickable, editable, scrollable, enabled, left, top, right, bottom
        );
    }

    private static UiElementInfo elWithHint(
        String viewId, String className, String contentDesc, String text, String hint,
        boolean clickable, boolean editable, boolean scrollable, boolean enabled,
        int left, int top, int right, int bottom
    ) {
        return new UiElementInfo(
            viewId, className, contentDesc, text, hint,
            clickable, editable, scrollable, enabled, left, top, right, bottom
        );
    }

    // -------------------------------------------------------------------------
    // 1. Photo Picker without visible filenames (visual match succeeds)
    // -------------------------------------------------------------------------
    @Test
    public void photoPickerWithoutVisibleFilenames_identifiesViaVisualMatch() throws Exception {
        String projectId = "proj-visual-grid";
        ProjectRepository repo = createProject(projectId, 1);
        FakeRichHandoff handoff = new FakeRichHandoff(repo);
        PickerScenarioDriver driver = new PickerScenarioDriver(PickerScenario.VISUAL_ONLY_GRID);
        List<LiveDiagnostics> diags = new ArrayList<>();

        GoogleFlowStepAutomation automation = new GoogleFlowStepAutomation(
            repo, driver, new ArtifactVerifier(new FakeMediaProbe()),
            grantedController(), handoff, new FakeClipImporter(repo),
            120L, 600L, 600L, 10L, true
        );

        StepOutcome outcome = automation.execute(projectId, 0, d -> diags.add(d.copy()));
        assertEquals("Failed: " + outcome.waitingReason + " / " + outcome.detail,
            StepOutcome.Type.COMPLETED, outcome.type);
        assertEquals("Must click the visually matched tile (tile_2), never the first tile!",
            Collections.singletonList("picker_tile_2"), driver.selectedPickerTiles);
        assertTrue("Telemetry must record visual match method",
            diags.stream().anyMatch(d -> d.imageMatchMethod.contains("VISUAL")));
        assertNoDurationControlTouched(driver);
    }

    // -------------------------------------------------------------------------
    // 2. Delayed MediaStore visibility -> automatic recovery re-verifies & reopens picker
    // -------------------------------------------------------------------------
    @Test
    public void delayedMediaStoreVisibility_recoversAndReopensPickerAutomatically() throws Exception {
        String projectId = "proj-delayed-visibility";
        ProjectRepository repo = createProject(projectId, 1);
        FakeRichHandoff handoff = new FakeRichHandoff(repo);
        PickerScenarioDriver driver = new PickerScenarioDriver(PickerScenario.DELAYED_VISIBILITY_THEN_FOUND);
        List<LiveDiagnostics> diags = new ArrayList<>();

        GoogleFlowStepAutomation automation = new GoogleFlowStepAutomation(
            repo, driver, new ArtifactVerifier(new FakeMediaProbe()),
            grantedController(), handoff, new FakeClipImporter(repo),
            120L, 600L, 600L, 10L, true
        );

        StepOutcome outcome = automation.execute(projectId, 0, d -> diags.add(d.copy()));
        assertEquals("Failed: " + outcome.waitingReason + " / " + outcome.detail,
            StepOutcome.Type.COMPLETED, outcome.type);
        assertTrue("Picker should have been opened at least twice during automatic recovery",
            driver.pickerOpenCount >= 2);
        assertTrue("Recovery attempt diagnostic must increment",
            diags.stream().anyMatch(d -> d.recoveryAttempt >= 1));
        assertEquals(Collections.singletonList("scene_1_exact_card"), driver.selectedPickerTiles);
    }

    // -------------------------------------------------------------------------
    // 3. Collections tab -> JARVIS_Flow album navigation
    // -------------------------------------------------------------------------
    @Test
    public void collectionsTabNavigation_opensJarvisFlowAlbumAndSelectsExactScene() throws Exception {
        String projectId = "proj-collections";
        ProjectRepository repo = createProject(projectId, 1);
        FakeRichHandoff handoff = new FakeRichHandoff(repo);
        PickerScenarioDriver driver = new PickerScenarioDriver(PickerScenario.COLLECTIONS_ALBUM);
        List<LiveDiagnostics> diags = new ArrayList<>();

        GoogleFlowStepAutomation automation = new GoogleFlowStepAutomation(
            repo, driver, new ArtifactVerifier(new FakeMediaProbe()),
            grantedController(), handoff, new FakeClipImporter(repo),
            120L, 600L, 600L, 10L, true
        );

        StepOutcome outcome = automation.execute(projectId, 0, d -> diags.add(d.copy()));
        assertEquals("Failed: " + outcome.waitingReason + " / " + outcome.detail,
            StepOutcome.Type.COMPLETED, outcome.type);
        assertTrue("Must tap Collections tab", driver.clickedIds.contains("tab_collections"));
        assertTrue("Must tap JARVIS_Flow album", driver.clickedIds.contains("album_jarvis_flow"));
        assertEquals(Collections.singletonList("album_scene_1_exact"), driver.selectedPickerTiles);
        assertTrue("Telemetry must record STRATEGY_B_COLLECTIONS_ALBUM",
            diags.stream().anyMatch(d -> "STRATEGY_B_COLLECTIONS_ALBUM".equals(d.pickerSearchStrategy)));
    }

    // -------------------------------------------------------------------------
    // 4. Overflow menu -> Browse -> DocumentsUI exact folder/file navigation
    // -------------------------------------------------------------------------
    @Test
    public void overflowBrowseToDocumentsUi_navigatesExactProjectFolderAndSelectsFile() throws Exception {
        String projectId = "proj-docui-01";
        ProjectRepository repo = createProject(projectId, 1);
        FakeRichHandoff handoff = new FakeRichHandoff(repo);
        PickerScenarioDriver driver = new PickerScenarioDriver(PickerScenario.DOCUMENTS_UI_EXACT_PATH);
        List<LiveDiagnostics> diags = new ArrayList<>();

        GoogleFlowStepAutomation automation = new GoogleFlowStepAutomation(
            repo, driver, new ArtifactVerifier(new FakeMediaProbe()),
            grantedController(), handoff, new FakeClipImporter(repo),
            120L, 600L, 600L, 10L, true
        );

        StepOutcome outcome = automation.execute(projectId, 0, d -> diags.add(d.copy()));
        assertEquals("Failed: " + outcome.waitingReason + " / " + outcome.detail,
            StepOutcome.Type.COMPLETED, outcome.type);
        assertTrue("Must open overflow menu", driver.clickedIds.contains("picker_more_options"));
        assertTrue("Must choose Browse", driver.clickedIds.contains("menu_browse"));
        assertTrue("Must enter Pictures folder", driver.clickedIds.contains("doc_folder_pictures"));
        assertTrue("Must enter JARVIS_Flow folder", driver.clickedIds.contains("doc_folder_jarvis_flow"));
        assertTrue("Must enter project folder", driver.clickedIds.contains("doc_folder_proj"));
        assertEquals(Collections.singletonList("doc_exact_scene_1"), driver.selectedPickerTiles);
        assertTrue("Telemetry must record DOCUMENTS_UI_EXACT_PATH",
            diags.stream().anyMatch(d -> "DOCUMENTS_UI_EXACT_PATH".equals(d.imageMatchMethod)));
    }

    // -------------------------------------------------------------------------
    // 5. Duplicate accessibility nodes (parent + child) deduplicated cleanly
    // -------------------------------------------------------------------------
    @Test
    public void duplicateAccessibilityNodes_deduplicatedCleanlyWithoutFalseDuplicateError() {
        List<UiElementInfo> elements = Arrays.asList(
            el("card_outer", "FrameLayout", "JARVIS_Flow_Scene_0001.png", "", true, false, false, true, 10, 400, 350, 740),
            el("card_inner_img", "ImageView", "JARVIS_Flow_Scene_0001.png", "", false, false, false, true, 14, 404, 346, 736),
            el("unrelated_photo", "ImageView", "IMG_20250101_000001.jpg", "", true, false, false, true, 360, 400, 700, 740)
        );
        SceneImageMatchResult match = UiCheckHelper.findExactSceneImageCandidates(elements, "JARVIS_Flow_Scene_0001.png");
        assertEquals(2, match.rawMatchCount);
        assertEquals(1, match.deduplicatedCount);
        assertFalse("Overlapping parent/child nodes must NOT be treated as distinct duplicates", match.hasDistinctDuplicates);
        assertNotNull(match.uniqueMatch);
        assertEquals("card_outer", match.uniqueMatch.viewId);
        assertFalse(UiCheckHelper.hasDuplicateSceneImageMatch(elements, "JARVIS_Flow_Scene_0001.png"));

        // Also test equal-selector unbounded parent/child pair (previously falsely flagged as duplicate)
        List<UiElementInfo> unboundedPair = Arrays.asList(
            el("outer_empty", "FrameLayout", "JARVIS_Flow_Scene_0001", "", true, false, false, true, 0, 0, 0, 0),
            el("inner_empty", "TextView", "", "JARVIS_Flow_Scene_0001", false, false, false, true, 0, 0, 0, 0)
        );
        SceneImageMatchResult unboundedMatch = UiCheckHelper.findExactSceneImageCandidates(unboundedPair, "JARVIS_Flow_Scene_0001");
        assertNotNull(unboundedMatch.uniqueMatch);
        assertFalse(unboundedMatch.hasDistinctDuplicates);
    }

    // -------------------------------------------------------------------------
    // 6. Distinct duplicate staging files flagged & resolved safely via DocumentsUI
    // -------------------------------------------------------------------------
    @Test
    public void duplicateDistinctStagingFiles_flaggedAsDuplicateAndSafelyResolvedViaDocumentsUi() throws Exception {
        List<UiElementInfo> dupGrid = Arrays.asList(
            el("dup_card_1", "ImageView", "JARVIS_Flow_Scene_0001.png", "", true, false, false, true, 10, 400, 350, 740),
            el("dup_card_2", "ImageView", "JARVIS_Flow_Scene_0001.png", "", true, false, false, true, 370, 400, 710, 740)
        );
        SceneImageMatchResult dupRes = UiCheckHelper.findExactSceneImageCandidates(dupGrid, "JARVIS_Flow_Scene_0001.png");
        assertTrue("Two non-overlapping matching cards MUST be flagged as distinct duplicates", dupRes.hasDistinctDuplicates);
        assertNull("Must NOT blindly select either duplicate card", dupRes.uniqueMatch);
        assertEquals(2, dupRes.deduplicatedCount);

        // End-to-end: FlowPhotoPickerNavigator refuses duplicate cards on Photos tab and resolves via DocumentsUI
        String projectId = "proj-dup-resolve";
        ProjectRepository repo = createProject(projectId, 1);
        FakeRichHandoff handoff = new FakeRichHandoff(repo);
        PickerScenarioDriver driver = new PickerScenarioDriver(PickerScenario.DUPLICATE_PHOTOS_RESOLVED_BY_DOCUI);

        GoogleFlowStepAutomation automation = new GoogleFlowStepAutomation(
            repo, driver, new ArtifactVerifier(new FakeMediaProbe()),
            grantedController(), handoff, new FakeClipImporter(repo),
            120L, 600L, 600L, 10L, true
        );

        StepOutcome outcome = automation.execute(projectId);
        assertEquals("Failed: " + outcome.waitingReason + " / " + outcome.detail,
            StepOutcome.Type.COMPLETED, outcome.type);
        assertFalse("Must NOT click ambiguous dup_card_1", driver.clickedIds.contains("dup_card_1"));
        assertFalse("Must NOT click ambiguous dup_card_2", driver.clickedIds.contains("dup_card_2"));
        assertEquals(Collections.singletonList("doc_exact_scene_1"), driver.selectedPickerTiles);
    }

    // -------------------------------------------------------------------------
    // 7. Invalid / IS_PENDING=1 MediaStore record triggers republish before picker
    // -------------------------------------------------------------------------
    @Test
    public void invalidOrPendingMediaStoreRecord_triggersRepublishBeforePickerSelection() throws Exception {
        String projectId = "proj-pending-republish";
        ProjectRepository repo = createProject(projectId, 1);
        File src = repo.resolveArtifactFile(projectId, "artifacts/images/scene_1.png");
        String sha = ProjectRepository.computeSha256Hex(src);

        // Seed a stale/pending MediaStore record
        repo.updateWorkflowArtifacts(projectId, data -> {
            PublishResult pending = new PublishResult(
                null, "content://media/external/images/media/999", 999L,
                "JARVIS_Flow_Scene_0001.png",
                "Pictures/JARVIS_Flow/proj-pending-republish",
                "proj-pending-republish",
                "image/png", src.length(), 1080, 1920,
                sha, sha, false, false,
                GoogleFlowImageHandoff.STATUS_PENDING_STUCK, "IS_PENDING=1", 100L
            );
            JSONObject map = new JSONObject();
            map.put("1", pending.toJson());
            data.put("googleFlowPublishedImages", map);
        });

        FakeRichHandoff handoff = new FakeRichHandoff(repo);
        PickerScenarioDriver driver = new PickerScenarioDriver(PickerScenario.EXACT_METADATA_MATCH);

        GoogleFlowStepAutomation automation = new GoogleFlowStepAutomation(
            repo, driver, new ArtifactVerifier(new FakeMediaProbe()),
            grantedController(), handoff, new FakeClipImporter(repo),
            120L, 600L, 600L, 10L, true
        );

        StepOutcome outcome = automation.execute(projectId);
        assertEquals("Failed: " + outcome.waitingReason + " / " + outcome.detail,
            StepOutcome.Type.COMPLETED, outcome.type);
        assertEquals("Must republish when prior record has isPendingCleared=false", 1, handoff.publishCalls.get());
        assertEquals(0, handoff.reuseVerifyCalls.get());

        // Now verify if a valid persisted record fails live MediaStore verification, it ALSO republishes cleanly
        String liveInvalidProj = "proj-live-invalid";
        ProjectRepository repo2 = createProject(liveInvalidProj, 1);
        File src2 = repo2.resolveArtifactFile(liveInvalidProj, "artifacts/images/scene_1.png");
        String sha2 = ProjectRepository.computeSha256Hex(src2);
        repo2.updateWorkflowArtifacts(liveInvalidProj, data -> {
            PublishResult valid = new PublishResult(
                null, "content://media/external/images/media/888", 888L,
                "JARVIS_Flow_Scene_0001.png",
                "Pictures/JARVIS_Flow/proj-live-invalid",
                "proj-live-invalid",
                "image/png", src2.length(), 1080, 1920,
                sha2, sha2, false, true,
                GoogleFlowImageHandoff.STATUS_VERIFIED_PUBLISHED, "verified", 100L
            );
            JSONObject map = new JSONObject();
            map.put("1", valid.toJson());
            data.put("googleFlowPublishedImages", map);
        });
        FakeRichHandoff liveInvalidHandoff = new FakeRichHandoff(repo2);
        liveInvalidHandoff.nextVerifyReturnsInvalid = true;
        PickerScenarioDriver driver2 = new PickerScenarioDriver(PickerScenario.EXACT_METADATA_MATCH);
        GoogleFlowStepAutomation automation2 = new GoogleFlowStepAutomation(
            repo2, driver2, new ArtifactVerifier(new FakeMediaProbe()),
            grantedController(), liveInvalidHandoff, new FakeClipImporter(repo2),
            120L, 600L, 600L, 10L, true
        );
        StepOutcome outcome2 = automation2.execute(liveInvalidProj);
        assertEquals("Failed: " + outcome2.waitingReason + " / " + outcome2.detail,
            StepOutcome.Type.COMPLETED, outcome2.type);
        assertEquals(1, liveInvalidHandoff.reuseVerifyCalls.get());
        assertEquals("Must republish after live MediaStore check rejects stale copy", 1, liveInvalidHandoff.publishCalls.get());

        // And when production rich handoff returns stuck IS_PENDING=1, stops cleanly with FLOW_IMAGE_MEDIASTORE_PENDING
        String pendingFailProj = "proj-pending-stuck";
        ProjectRepository repo3 = createProject(pendingFailProj, 1);
        FakeRichHandoff stuckHandoff = new FakeRichHandoff(repo3);
        stuckHandoff.alwaysReturnPendingStuck = true;
        GoogleFlowStepAutomation automation3 = new GoogleFlowStepAutomation(
            repo3, new PickerScenarioDriver(PickerScenario.EXACT_METADATA_MATCH),
            new ArtifactVerifier(new FakeMediaProbe()),
            grantedController(), stuckHandoff, new FakeClipImporter(repo3),
            120L, 600L, 600L, 10L, true
        );
        StepOutcome pendingOut = automation3.execute(pendingFailProj);
        assertEquals(StepOutcome.Type.WAITING_USER, pendingOut.type);
        assertEquals("FLOW_IMAGE_MEDIASTORE_PENDING", pendingOut.waitingReason);
    }

    // -------------------------------------------------------------------------
    // 8. FlowPickerVisualMatcher unit checks (portrait center crop, ambiguous, flat, low-conf)
    // -------------------------------------------------------------------------
    @Test
    public void visualMatcher_centerSquareCropMatchesPortraitAndRejectsAmbiguousLowConfAndFlatTiles() {
        int[] portrait = buildGradientPattern(180, 320, 0xFFE03020, 0xFF1030D0, 0xFFF0D010);
        int[] distractorA = buildGradientPattern(180, 180, 0xFF108020, 0xFF053010, 0xFF40B060);
        int[] distractorB = buildGradientPattern(180, 180, 0xFF302050, 0xFF9050B0, 0xFF101030);
        int[] flatTile = new int[180 * 180];
        Arrays.fill(flatTile, 0xFF808080);

        // Extract exact center square crop of portrait (simulating Android 16 1:1 grid tile)
        int[] centerCropTile = cropCenterSquare(portrait, 180, 320);

        ImageSignature srcFull = FlowPickerVisualMatcher.computeSignature(portrait, 180, 320);
        ImageSignature srcSq = FlowPickerVisualMatcher.computeCenterSquareSignature(portrait, 180, 320);

        UiElementInfo t1 = el("t1", "ImageView", "", "", true, false, false, true, 0, 400, 340, 740);
        UiElementInfo t2 = el("t2", "ImageView", "", "", true, false, false, true, 360, 400, 700, 740);
        UiElementInfo t3 = el("t3", "ImageView", "", "", true, false, false, true, 720, 400, 1060, 740);
        UiElementInfo tFlat = el("tFlat", "ImageView", "", "", true, false, false, true, 0, 760, 340, 1100);

        // Unique match succeeds on center-cropped tile
        MatchResult unique = FlowPickerVisualMatcher.findUniqueThumbnailMatch(
            Arrays.asList(
                new CandidateThumbnail(t1, FlowPickerVisualMatcher.computeSignature(distractorA, 180, 180)),
                new CandidateThumbnail(t2, FlowPickerVisualMatcher.computeSignature(centerCropTile, 180, 180)),
                new CandidateThumbnail(t3, FlowPickerVisualMatcher.computeSignature(distractorB, 180, 180)),
                new CandidateThumbnail(tFlat, FlowPickerVisualMatcher.computeSignature(flatTile, 180, 180))
            ),
            srcFull, srcSq,
            FlowPickerVisualMatcher.DEFAULT_MIN_CONFIDENCE,
            FlowPickerVisualMatcher.DEFAULT_MIN_MARGIN
        );
        assertTrue("Expected unique center-crop match: " + unique.reason, unique.matched);
        assertEquals("t2", unique.bestElement.viewId);
        assertTrue(unique.bestScore >= 0.98);

        // Ambiguous duplicate pair must be rejected
        MatchResult ambiguous = FlowPickerVisualMatcher.findUniqueThumbnailMatch(
            Arrays.asList(
                new CandidateThumbnail(t1, FlowPickerVisualMatcher.computeSignature(centerCropTile, 180, 180)),
                new CandidateThumbnail(t2, FlowPickerVisualMatcher.computeSignature(centerCropTile, 180, 180))
            ),
            srcFull, srcSq,
            FlowPickerVisualMatcher.DEFAULT_MIN_CONFIDENCE,
            FlowPickerVisualMatcher.DEFAULT_MIN_MARGIN
        );
        assertFalse("Ambiguous identical tiles MUST be rejected", ambiguous.matched);
        assertTrue(ambiguous.ambiguous);

        // Low-confidence distractors only must be rejected
        MatchResult lowConf = FlowPickerVisualMatcher.findUniqueThumbnailMatch(
            Arrays.asList(
                new CandidateThumbnail(t1, FlowPickerVisualMatcher.computeSignature(distractorA, 180, 180)),
                new CandidateThumbnail(t2, FlowPickerVisualMatcher.computeSignature(distractorB, 180, 180))
            ),
            srcFull, srcSq,
            FlowPickerVisualMatcher.DEFAULT_MIN_CONFIDENCE,
            FlowPickerVisualMatcher.DEFAULT_MIN_MARGIN
        );
        assertFalse("Low-confidence unrelated tiles MUST be rejected", lowConf.matched);

        // Flat single-color tile must never match textured image
        assertEquals(0.0,
            FlowPickerVisualMatcher.compare(srcSq, FlowPickerVisualMatcher.computeSignature(flatTile, 180, 180)),
            0.0001);
    }

    // -------------------------------------------------------------------------
    // 9. Wrong image attachment detected -> removed -> picker retried -> verified
    // -------------------------------------------------------------------------
    @Test
    public void wrongImageAttachment_removedAndRetriedUntilVerified() throws Exception {
        String projectId = "proj-wrong-attach";
        ProjectRepository repo = createProject(projectId, 1);
        FakeRichHandoff handoff = new FakeRichHandoff(repo);
        PickerScenarioDriver driver = new PickerScenarioDriver(PickerScenario.WRONG_ATTACHMENT_THEN_CORRECT);
        List<LiveDiagnostics> diags = new ArrayList<>();

        GoogleFlowStepAutomation automation = new GoogleFlowStepAutomation(
            repo, driver, new ArtifactVerifier(new FakeMediaProbe()),
            grantedController(), handoff, new FakeClipImporter(repo),
            120L, 600L, 600L, 10L, true
        );

        StepOutcome outcome = automation.execute(projectId, 0, d -> diags.add(d.copy()));
        assertEquals("Failed: " + outcome.waitingReason + " / " + outcome.detail,
            StepOutcome.Type.COMPLETED, outcome.type);
        assertTrue("Must click Remove on mismatched attachment", driver.clickedIds.contains("remove_attached_image"));
        assertTrue("Must retry picker after removing wrong image", driver.pickerOpenCount >= 2);
        assertTrue("Must record WRONG_IMAGE_MISMATCH then VERIFIED_VISUAL_MATCH",
            diags.stream().anyMatch(d -> "WRONG_IMAGE_MISMATCH".equals(d.attachmentVerificationStatus))
                && diags.stream().anyMatch(d -> "VERIFIED_VISUAL_MATCH".equals(d.attachmentVerificationStatus)));
        assertTrue("Must NOT click Generate while uploading", !driver.clickedGenerateWhileUploading);
    }

    // -------------------------------------------------------------------------
    // 10. Resume from COMPOSER_READY reuses persisted valid PublishResult (no duplicate publish)
    // -------------------------------------------------------------------------
    @Test
    public void resumeFromComposerReady_reusesValidPersistedPublishResultWithoutRepublishing() throws Exception {
        String projectId = "proj-resume-composer";
        ProjectRepository repo = createProject(projectId, 1);
        File src = repo.resolveArtifactFile(projectId, "artifacts/images/scene_1.png");
        String sha = ProjectRepository.computeSha256Hex(src);
        repo.updateWorkflowArtifacts(projectId, data -> {
            data.put("googleFlowCheckpoint", GoogleFlowStepAutomation.CHECKPOINT_COMPOSER_READY);
            data.put("googleFlowCurrentScene", 1);
            PublishResult valid = new PublishResult(
                null, "content://media/external/images/media/42", 42L,
                "JARVIS_Flow_Scene_0001.png",
                "Pictures/JARVIS_Flow/proj-resume-composer",
                "proj-resume-composer",
                "image/png", src.length(), 1080, 1920,
                sha, sha, false, true,
                GoogleFlowImageHandoff.STATUS_VERIFIED_PUBLISHED, "verified", System.currentTimeMillis()
            );
            JSONObject map = new JSONObject();
            map.put("1", valid.toJson());
            data.put("googleFlowPublishedImages", map);
        });

        FakeRichHandoff handoff = new FakeRichHandoff(repo);
        PickerScenarioDriver driver = new PickerScenarioDriver(PickerScenario.RESUME_AT_COMPOSER);
        List<LiveDiagnostics> diags = new ArrayList<>();

        GoogleFlowStepAutomation automation = new GoogleFlowStepAutomation(
            repo, driver, new ArtifactVerifier(new FakeMediaProbe()),
            grantedController(), handoff, new FakeClipImporter(repo),
            120L, 600L, 600L, 10L, true
        );

        StepOutcome outcome = automation.execute(projectId, 0, d -> diags.add(d.copy()));
        assertEquals("Failed: " + outcome.waitingReason + " / " + outcome.detail,
            StepOutcome.Type.COMPLETED, outcome.type);
        assertEquals("Must verify existing MediaStore copy without creating a duplicate", 1, handoff.reuseVerifyCalls.get());
        assertEquals("Must NOT republish when persisted MediaStore copy is still valid", 0, handoff.publishCalls.get());
        assertTrue("Telemetry must report REUSED_EXISTING",
            diags.stream().anyMatch(d -> GoogleFlowImageHandoff.STATUS_REUSED_EXISTING.equals(d.mediaStorePublishStatus)));
    }

    // -------------------------------------------------------------------------
    // 11. Resume after IMAGE_PUBLISHED completes picker & upload verification
    // -------------------------------------------------------------------------
    @Test
    public void resumeAfterImagePublished_completesPickerAndUploadVerification() throws Exception {
        String projectId = "proj-resume-published";
        ProjectRepository repo = createProject(projectId, 1);
        File src = repo.resolveArtifactFile(projectId, "artifacts/images/scene_1.png");
        String sha = ProjectRepository.computeSha256Hex(src);
        repo.updateWorkflowArtifacts(projectId, data -> {
            data.put("googleFlowCheckpoint", GoogleFlowStepAutomation.CHECKPOINT_IMAGE_PUBLISHED);
            data.put("googleFlowCurrentScene", 1);
            PublishResult valid = new PublishResult(
                null, "content://media/external/images/media/77", 77L,
                "JARVIS_Flow_Scene_0001.png",
                "Pictures/JARVIS_Flow/proj-resume-published",
                "proj-resume-published",
                "image/png", src.length(), 1080, 1920,
                sha, sha, false, true,
                GoogleFlowImageHandoff.STATUS_VERIFIED_PUBLISHED, "verified", System.currentTimeMillis()
            );
            JSONObject map = new JSONObject();
            map.put("1", valid.toJson());
            data.put("googleFlowPublishedImages", map);
        });

        FakeRichHandoff handoff = new FakeRichHandoff(repo);
        PickerScenarioDriver driver = new PickerScenarioDriver(PickerScenario.EXACT_METADATA_MATCH);

        GoogleFlowStepAutomation automation = new GoogleFlowStepAutomation(
            repo, driver, new ArtifactVerifier(new FakeMediaProbe()),
            grantedController(), handoff, new FakeClipImporter(repo),
            120L, 600L, 600L, 10L, true
        );

        StepOutcome outcome = automation.execute(projectId);
        assertEquals(StepOutcome.Type.COMPLETED, outcome.type);
        assertEquals(0, handoff.publishCalls.get());
        assertEquals(1, handoff.reuseVerifyCalls.get());
        assertEquals(Collections.singletonList("scene_1_exact_card"), driver.selectedPickerTiles);
    }

    // -------------------------------------------------------------------------
    // 12. Search Google Photos never picks unrelated first result; accepts only verified hit
    // -------------------------------------------------------------------------
    @Test
    public void searchGooglePhotos_neverPicksUnrelatedFirstResultAndAcceptsOnlyVerifiedHit() throws Exception {
        // Case A: Only unrelated result returned -> must NOT click first result
        String projUnrelated = "proj-search-unrelated";
        ProjectRepository repoA = createProject(projUnrelated, 1);
        PickerScenarioDriver driverA = new PickerScenarioDriver(PickerScenario.SEARCH_UNRELATED_ONLY);
        GoogleFlowStepAutomation autoA = new GoogleFlowStepAutomation(
            repoA, driverA, new ArtifactVerifier(new FakeMediaProbe()),
            grantedController(), new FakeRichHandoff(repoA), new FakeClipImporter(repoA),
            100L, 500L, 500L, 10L, true
        );
        StepOutcome outA = autoA.execute(projUnrelated);
        assertEquals(StepOutcome.Type.WAITING_USER, outA.type);
        assertEquals("FLOW_SCENE_IMAGE_NOT_UNIQUELY_IDENTIFIED", outA.waitingReason);
        assertFalse("Must NEVER select unrelated first search result!",
            driverA.clickedIds.contains("unrelated_search_result_0"));

        // Case B: Exact verified result inside Search -> succeeds
        String projExact = "proj-search-exact";
        ProjectRepository repoB = createProject(projExact, 1);
        PickerScenarioDriver driverB = new PickerScenarioDriver(PickerScenario.SEARCH_EXACT_HIT);
        GoogleFlowStepAutomation autoB = new GoogleFlowStepAutomation(
            repoB, driverB, new ArtifactVerifier(new FakeMediaProbe()),
            grantedController(), new FakeRichHandoff(repoB), new FakeClipImporter(repoB),
            100L, 500L, 500L, 10L, true
        );
        StepOutcome outB = autoB.execute(projExact);
        assertEquals("Failed: " + outB.waitingReason + " / " + outB.detail,
            StepOutcome.Type.COMPLETED, outB.type);
        assertFalse("Must NOT click unrelated result before exact match",
            driverB.clickedIds.contains("unrelated_search_result_0"));
        assertEquals(Collections.singletonList("search_exact_scene_1"), driverB.selectedPickerTiles);
    }

    // -------------------------------------------------------------------------
    // 13. Full 4-scene automatic continuation without touching duration controls
    // -------------------------------------------------------------------------
    @Test
    public void fullFourSceneContinuation_completesAllScenesWithoutTouchingDurationControls() throws Exception {
        String projectId = "proj-four-scenes";
        ProjectRepository repo = createProject(projectId, 4);
        FakeRichHandoff handoff = new FakeRichHandoff(repo);
        PickerScenarioDriver driver = new PickerScenarioDriver(PickerScenario.FOUR_SCENES_EXACT);

        GoogleFlowStepAutomation automation = new GoogleFlowStepAutomation(
            repo, driver, new ArtifactVerifier(new FakeMediaProbe()),
            grantedController(), handoff, new FakeClipImporter(repo),
            120L, 600L, 600L, 10L, true
        );

        StepOutcome outcome = automation.execute(projectId);
        assertEquals("Failed: " + outcome.waitingReason + " / " + outcome.detail,
            StepOutcome.Type.COMPLETED, outcome.type);
        assertEquals(4, handoff.publishCalls.get());
        assertEquals(Arrays.asList(
            "scene_1_exact_card", "scene_2_exact_card", "scene_3_exact_card", "scene_4_exact_card"
        ), driver.selectedPickerTiles);
        assertEquals(4, driver.enteredPrompts.size());
        assertNoDurationControlTouched(driver);
        JSONObject artifacts = repo.loadWorkflowArtifacts(projectId);
        assertEquals(4, artifacts.optJSONArray("generatedClips").length());
    }

    // -------------------------------------------------------------------------
    // 14. GoogleFlowImageHandoff pure-Java helpers (magic bytes, path sanitization, JSON round-trip)
    // -------------------------------------------------------------------------
    @Test
    public void imageHandoffHelpers_detectMagicBytesSanitizeProjectIdAndRoundTripPublishResultJson() throws Exception {
        File pngFile = tempFolder.newFile("fake_ext_is_jpg.jpg");
        Files.write(pngFile.toPath(), new byte[]{(byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0, 0, 0, 0});
        ImageFormat pngFmt = GoogleFlowImageHandoff.detectImageFormat(pngFile);
        assertEquals(".png", pngFmt.extension);
        assertEquals("image/png", pngFmt.mimeType);

        File jpgFile = tempFolder.newFile("fake_ext_is_png.png");
        Files.write(jpgFile.toPath(), new byte[]{(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0, 0, 0});
        ImageFormat jpgFmt = GoogleFlowImageHandoff.detectImageFormat(jpgFile);
        assertEquals(".jpg", jpgFmt.extension);
        assertEquals("image/jpeg", jpgFmt.mimeType);

        File webpFile = tempFolder.newFile("sample.bin");
        Files.write(webpFile.toPath(), new byte[]{'R', 'I', 'F', 'F', 1, 2, 3, 4, 'W', 'E', 'B', 'P'});
        ImageFormat webpFmt = GoogleFlowImageHandoff.detectImageFormat(webpFile);
        assertEquals(".webp", webpFmt.extension);
        assertEquals("image/webp", webpFmt.mimeType);

        assertEquals("proj_123_abc", GoogleFlowImageHandoff.sanitizeProjectFolderSegment("../proj 123/abc?"));
        assertEquals("default_project", GoogleFlowImageHandoff.sanitizeProjectFolderSegment("///"));
        assertEquals("JARVIS_Flow_Scene_0004.webp", GoogleFlowImageHandoff.buildDisplayName(4, ".webp"));

        PublishResult original = new PublishResult(
            null, "content://media/external/images/media/55", 55L,
            "JARVIS_Flow_Scene_0002.jpg", "Pictures/JARVIS_Flow/p1", "p1", "image/jpeg",
            12345L, 1080, 1920, "abc123", "abc123", true, true,
            GoogleFlowImageHandoff.STATUS_REUSED_EXISTING, "reused", 99999L
        );
        assertTrue(original.isUsable());
        PublishResult roundTripped = PublishResult.fromJson(original.toJson());
        assertNotNull(roundTripped);
        assertTrue(roundTripped.isUsable());
        assertEquals(original.uriString, roundTripped.uriString);
        assertEquals(original.displayName, roundTripped.displayName);
        assertEquals(original.relativePath, roundTripped.relativePath);
        assertEquals(original.mimeType, roundTripped.mimeType);
        assertEquals(original.sourceSha256, roundTripped.sourceSha256);
        assertEquals(original.publishedSha256, roundTripped.publishedSha256);
        assertEquals(original.status, roundTripped.status);

        // LiveDiagnostics JSON round-trip preserves all 16 new fields
        LiveDiagnostics diag = new LiveDiagnostics();
        diag.originalSceneImageUri = "file:///scene_1.png";
        diag.publishedMediaStoreUri = "content://media/external/images/media/55";
        diag.publishedFilename = "JARVIS_Flow_Scene_0001.png";
        diag.publishedFolder = "Pictures/JARVIS_Flow/p1";
        diag.sourceSha256 = "srcsha";
        diag.publishedSha256 = "pubsha";
        diag.mediaStorePublishStatus = "VERIFIED_PUBLISHED";
        diag.pickerCurrentTab = "COLLECTIONS";
        diag.pickerSearchStrategy = "STRATEGY_B_COLLECTIONS_ALBUM";
        diag.matchedThumbnailCount = 2;
        diag.deduplicatedCandidateCount = 1;
        diag.imageMatchMethod = "EXACT_FILENAME_A11Y";
        diag.imageSelectionStatus = "SELECTED";
        diag.attachmentVerificationStatus = "VERIFIED_VISUAL_MATCH";
        diag.recoveryAttempt = 1;
        diag.nextAutomaticAction = "Insert animation prompt";

        LiveDiagnostics back = LiveDiagnostics.fromJson(diag.toJson());
        assertEquals(diag.originalSceneImageUri, back.originalSceneImageUri);
        assertEquals(diag.publishedMediaStoreUri, back.publishedMediaStoreUri);
        assertEquals(diag.publishedFilename, back.publishedFilename);
        assertEquals(diag.publishedFolder, back.publishedFolder);
        assertEquals(diag.sourceSha256, back.sourceSha256);
        assertEquals(diag.publishedSha256, back.publishedSha256);
        assertEquals(diag.mediaStorePublishStatus, back.mediaStorePublishStatus);
        assertEquals(diag.pickerCurrentTab, back.pickerCurrentTab);
        assertEquals(diag.pickerSearchStrategy, back.pickerSearchStrategy);
        assertEquals(2, back.matchedThumbnailCount);
        assertEquals(1, back.deduplicatedCandidateCount);
        assertEquals(diag.imageMatchMethod, back.imageMatchMethod);
        assertEquals(diag.imageSelectionStatus, back.imageSelectionStatus);
        assertEquals(diag.attachmentVerificationStatus, back.attachmentVerificationStatus);
        assertEquals(1, back.recoveryAttempt);
        assertEquals(diag.nextAutomaticAction, back.nextAutomaticAction);
    }

    // --- Helpers & Scripted Driver ---

    private static void assertNoDurationControlTouched(PickerScenarioDriver driver) {
        for (String label : driver.clickedLabels) {
            String lower = label.toLowerCase(Locale.ROOT);
            assertFalse("Duration control touched: " + label,
                lower.contains("4s") || lower.contains("6s") || lower.contains("8s") || lower.contains("duration"));
        }
    }

    private static int[] buildGradientPattern(int w, int h, int c1, int c2, int c3) {
        int[] out = new int[w * h];
        for (int y = 0; y < h; y++) {
            float ty = y / (float) Math.max(1, h - 1);
            for (int x = 0; x < w; x++) {
                float tx = x / (float) Math.max(1, w - 1);
                int r = clampByte((int) ((((c1 >> 16) & 0xFF) * (1 - tx) + ((c2 >> 16) & 0xFF) * tx) * (1 - ty) + ((c3 >> 16) & 0xFF) * ty));
                int g = clampByte((int) ((((c1 >> 8) & 0xFF) * (1 - tx) + ((c2 >> 8) & 0xFF) * tx) * (1 - ty) + ((c3 >> 8) & 0xFF) * ty));
                int b = clampByte((int) (((c1 & 0xFF) * (1 - tx) + (c2 & 0xFF) * tx) * (1 - ty) + (c3 & 0xFF) * ty));
                out[y * w + x] = 0xFF000000 | (r << 16) | (g << 8) | b;
            }
        }
        return out;
    }

    private static int[] cropCenterSquare(int[] src, int w, int h) {
        int side = Math.min(w, h);
        int cx = (w - side) / 2;
        int cy = (h - side) / 2;
        int[] out = new int[side * side];
        for (int y = 0; y < side; y++) {
            System.arraycopy(src, (cy + y) * w + cx, out, y * side, side);
        }
        return out;
    }

    private static int clampByte(int v) {
        return Math.max(0, Math.min(255, v));
    }

    private ProjectRepository createProject(String projectId, int sceneCount) throws Exception {
        ProjectRepository repo = new ProjectRepository(tempFolder.getRoot());
        StringBuilder script = new StringBuilder();
        for (int i = 1; i <= sceneCount; i++) {
            if (i > 1) script.append("\n\n");
            script.append("सीन ").append(i).append(": यह दृश्य ").append(i).append(" परीक्षण है।");
        }
        ProjectResult saved = repo.saveProject(
            projectId, "Flow Photo Picker Recovery Test", script.toString(),
            "voice.mp3", "audio/mpeg", "AUDIO".getBytes(StandardCharsets.UTF_8)
        );
        assertTrue(saved.ok);

        ProjectResult loaded = repo.loadProject(projectId);
        List<String> scenes = YouTubeWorkflowPlanner.segmentScriptIntoScenes(loaded.project.originalScript);
        repo.saveWorkflowArtifacts(projectId, YouTubeWorkflowPlanner.buildWorkflowArtifactsJson(loaded.project, scenes));

        repo.updateWorkflowArtifacts(projectId, current -> {
            JSONArray imgPrompts = new JSONArray();
            JSONArray animPrompts = new JSONArray();
            JSONArray images = new JSONArray();
            for (int i = 1; i <= sceneCount; i++) {
                imgPrompts.put("Image prompt " + i);
                animPrompts.put("Animate scene " + i + " smoothly");
                try {
                    File img = repo.resolveArtifactFile(projectId, "artifacts/images/scene_" + i + ".png");
                    if (img.getParentFile() != null) img.getParentFile().mkdirs();
                    Files.write(img.toPath(), ("png-data-" + i).getBytes(StandardCharsets.UTF_8));
                    images.put(new JSONObject()
                        .put("sceneNumber", i)
                        .put("fileName", "scene_" + i + ".png")
                        .put("relativePath", "artifacts/images/scene_" + i + ".png")
                        .put("sha256", ProjectRepository.computeSha256Hex(img))
                    );
                } catch (Exception e) {
                    throw new IllegalStateException(e);
                }
            }
            current.put("chatgptImagePrompts", imgPrompts);
            current.put("chatgptImagePromptsVerified", true);
            current.put("chatgptAnimationPrompts", animPrompts);
            current.put("chatgptAnimationPromptsVerified", true);
            current.put("generatedImages", images);
        });
        return repo;
    }

    private static MediaPermissionController grantedController() {
        return new MediaPermissionController() {
            @Override public PermissionStatus checkStatus() { return PermissionStatus.FULL_GRANTED; }
            @Override public boolean requestPermission() { return false; }
            @Override public boolean hasWorkflowVideoPermission() { return true; }
        };
    }

    private static final class FakeMediaProbe implements ArtifactVerifier.MediaProbe {
        @Override public ImageProbeResult inspectImage(File file) {
            return new ImageProbeResult(true, 1080, 1920, "image/png", "ok");
        }
        @Override public VideoProbeResult inspectVideo(File file) {
            return new VideoProbeResult(true, true, false, 4000L, 1080, 1920, "video/mp4", "ok");
        }
    }

    private static final class FakeRichHandoff implements GoogleFlowStepAutomation.RichImageHandoffBridge {
        private final ProjectRepository repo;
        final AtomicInteger publishCalls = new AtomicInteger(0);
        final AtomicInteger reuseVerifyCalls = new AtomicInteger(0);
        boolean nextVerifyReturnsInvalid = false;
        boolean alwaysReturnPendingStuck = false;

        FakeRichHandoff(ProjectRepository repo) {
            this.repo = repo;
        }

        @Override
        public android.net.Uri publishSceneImage(File source, int sceneNumber) {
            return null;
        }

        @Override
        public PublishResult publishSceneImageRich(
            File source, String projectId, int sceneNumber, PublishResult priorPersisted
        ) throws IOException {
            publishCalls.incrementAndGet();
            String sha = ProjectRepository.computeSha256Hex(source);
            String folder = "Pictures/JARVIS_Flow/" + GoogleFlowImageHandoff.sanitizeProjectFolderSegment(projectId);
            String display = GoogleFlowImageHandoff.buildDisplayName(sceneNumber, ".png");
            if (alwaysReturnPendingStuck) {
                return new PublishResult(
                    null, "content://media/external/images/media/" + (500 + sceneNumber), 500L + sceneNumber,
                    display, folder, GoogleFlowImageHandoff.sanitizeProjectFolderSegment(projectId),
                    "image/png", source.length(), 1080, 1920, sha, sha, false, false,
                    GoogleFlowImageHandoff.STATUS_PENDING_STUCK, "IS_PENDING=1 timed out", System.currentTimeMillis()
                );
            }
            return new PublishResult(
                null, "content://media/external/images/media/" + (100 + sceneNumber), 100L + sceneNumber,
                display, folder, GoogleFlowImageHandoff.sanitizeProjectFolderSegment(projectId),
                "image/png", source.length(), 1080, 1920, sha, sha, false, true,
                GoogleFlowImageHandoff.STATUS_VERIFIED_PUBLISHED, "Published and verified", System.currentTimeMillis()
            );
        }

        @Override
        public PublishResult verifyPersistedCopy(PublishResult priorPersisted, String expectedSourceSha256) {
            reuseVerifyCalls.incrementAndGet();
            if (nextVerifyReturnsInvalid) {
                nextVerifyReturnsInvalid = false;
                return null;
            }
            if (priorPersisted != null && priorPersisted.isUsable()) {
                return new PublishResult(
                    priorPersisted.uri, priorPersisted.uriString, priorPersisted.mediaStoreId,
                    priorPersisted.displayName, priorPersisted.relativePath, priorPersisted.folderName,
                    priorPersisted.mimeType, priorPersisted.sizeBytes, priorPersisted.width, priorPersisted.height,
                    priorPersisted.sourceSha256, priorPersisted.publishedSha256, true, true,
                    GoogleFlowImageHandoff.STATUS_REUSED_EXISTING, "Reused verified copy", System.currentTimeMillis()
                );
            }
            return null;
        }
    }

    private static final class FakeClipImporter implements GoogleFlowStepAutomation.ClipImportBridge {
        private final ProjectRepository repo;

        FakeClipImporter(ProjectRepository repo) {
            this.repo = repo;
        }

        @Override
        public MediaStoreVideoScanner.Baseline captureDownloadBaseline() {
            return new MediaStoreVideoScanner.Baseline(0L, Collections.emptySet());
        }

        @Override
        public ImportResult waitAndImport(
            String projectId, int sceneNumber, MediaStoreVideoScanner.Baseline baseline, long timeoutMs
        ) {
            try {
                String rel = String.format(Locale.US, "artifacts/clips/clip_%d.mp4", sceneNumber);
                File target = repo.resolveArtifactFile(projectId, rel);
                if (target.getParentFile() != null) target.getParentFile().mkdirs();
                Files.write(target.toPath(), ("mp4-clip-" + sceneNumber).getBytes(StandardCharsets.UTF_8));
                String sha = ProjectRepository.computeSha256Hex(target);
                repo.updateWorkflowArtifacts(projectId, current -> {
                    JSONArray clips = current.optJSONArray("generatedClips");
                    if (clips == null) clips = new JSONArray();
                    JSONArray updated = new JSONArray();
                    for (int i = 0; i < clips.length(); i++) {
                        JSONObject c = clips.optJSONObject(i);
                        if (c != null && c.optInt("sceneNumber", 0) != sceneNumber) updated.put(c);
                    }
                    updated.put(new JSONObject()
                        .put("sceneNumber", sceneNumber)
                        .put("fileName", target.getName())
                        .put("relativePath", rel)
                        .put("sha256", sha)
                        .put("durationMs", 4000L)
                        .put("width", 1080)
                        .put("height", 1920)
                    );
                    current.put("generatedClips", updated);
                });
                return GoogleFlowClipImportService.success("Imported scene " + sceneNumber, target, sha);
            } catch (Exception e) {
                return GoogleFlowClipImportService.failure("FLOW_CLIP_IMPORT_FAILED", e.getMessage());
            }
        }
    }

    private enum PickerScenario {
        VISUAL_ONLY_GRID,
        DELAYED_VISIBILITY_THEN_FOUND,
        COLLECTIONS_ALBUM,
        DOCUMENTS_UI_EXACT_PATH,
        DUPLICATE_PHOTOS_RESOLVED_BY_DOCUI,
        EXACT_METADATA_MATCH,
        WRONG_ATTACHMENT_THEN_CORRECT,
        RESUME_AT_COMPOSER,
        SEARCH_UNRELATED_ONLY,
        SEARCH_EXACT_HIT,
        FOUR_SCENES_EXACT
    }

    private static final class PickerScenarioDriver implements AutomationDriver {
        private final PickerScenario scenario;
        private final AtomicLong seq = new AtomicLong(1);
        final List<String> clickedIds = new ArrayList<>();
        final List<String> clickedLabels = new ArrayList<>();
        final List<String> selectedPickerTiles = new ArrayList<>();
        final List<String> enteredPrompts = new ArrayList<>();
        int pickerOpenCount = 0;
        boolean clickedGenerateWhileUploading = false;

        private enum Screen {
            FLOW_COMPOSER,
            FLOW_UPLOADING,
            PICKER_PHOTOS,
            PICKER_COLLECTIONS,
            PICKER_ALBUM,
            PICKER_OVERFLOW_MENU,
            PICKER_SEARCH_RESULTS,
            DOC_ROOT,
            DOC_PICTURES,
            DOC_JARVIS_FLOW,
            DOC_PROJECT,
            FLOW_GENERATING,
            FLOW_VIDEO_READY
        }

        private Screen screen = Screen.FLOW_COMPOSER;
        private int activeScene = 1;
        private boolean hasAttachedImage = false;
        private boolean wrongImageAttached = false;
        private int uploadTicksRemaining = 0;
        private int genTicksRemaining = 0;
        private String enteredPrompt = "";
        private int searchQueryCount = 0;

        PickerScenarioDriver(PickerScenario scenario) {
            this.scenario = scenario;
        }

        @Override public boolean isAccessibilityRegistered() { return true; }
        @Override public boolean isAccessibilityConnected() { return true; }
        @Override public boolean launchApp(String targetAlias) { return true; }
        @Override public boolean launchUrl(String url, String targetAlias) { return false; }
        @Override public String getVerifiedPackage(String targetAlias) {
            if ("file_picker".equals(targetAlias)) {
                return screen.name().startsWith("DOC_")
                    ? JarvisAccessibilityService.PKG_DOCUMENTS_UI_GOOGLE
                    : JarvisAccessibilityService.PKG_GOOGLE_PHOTOPICKER;
            }
            return JarvisAccessibilityService.PKG_GOOGLE_FLOW;
        }
        @Override public long getUiTransitionSequence() { return seq.get(); }

        @Override
        public ActionOutcome waitForForeground(String targetAlias, long timeoutMs) {
            return inspectScreen(targetAlias);
        }

        @Override
        public ActionOutcome inspectScreen(String targetAlias) {
            if (screen == Screen.FLOW_UPLOADING) {
                if (uploadTicksRemaining > 0) {
                    uploadTicksRemaining--;
                    return ActionOutcome.inspection("uploading", JarvisAccessibilityService.PKG_GOOGLE_FLOW, buildElements());
                }
                screen = Screen.FLOW_COMPOSER;
            }
            if (screen == Screen.FLOW_GENERATING) {
                if (genTicksRemaining > 0) {
                    genTicksRemaining--;
                    return ActionOutcome.inspection("generating", JarvisAccessibilityService.PKG_GOOGLE_FLOW, buildElements());
                }
                screen = Screen.FLOW_VIDEO_READY;
            }
            String pkg = screen.name().startsWith("DOC_")
                ? JarvisAccessibilityService.PKG_DOCUMENTS_UI_GOOGLE
                : (screen.name().startsWith("PICKER_")
                    ? JarvisAccessibilityService.PKG_GOOGLE_PHOTOPICKER
                    : JarvisAccessibilityService.PKG_GOOGLE_FLOW);
            return ActionOutcome.inspection("ok", pkg, buildElements());
        }

        private List<UiElementInfo> buildElements() {
            List<UiElementInfo> els = new ArrayList<>();
            switch (screen) {
                case FLOW_COMPOSER:
                    els.add(el("prompt_box", "EditText", "Prompt", enteredPrompt, true, true, false, true, 40, 1500, 1040, 1700));
                    els.add(el("add_media_btn", "Button", "Add media", "Add media", true, false, false, true, 40, 1760, 360, 1880));
                    els.add(el("duration_4s", "Button", "4s", "4s", true, false, false, true, 400, 1760, 520, 1880));
                    els.add(el("duration_8s", "Button", "8s", "8s", true, false, false, true, 540, 1760, 660, 1880));
                    if (hasAttachedImage) {
                        els.add(el("attached_preview", "ImageView", "Attached image preview", "", false, false, false, true, 60, 1260, 260, 1460));
                        els.add(el("remove_attached_image", "ImageButton", "Remove image", "Remove", true, false, false, true, 230, 1240, 310, 1320));
                    }
                    els.add(el("generate_btn", "Button", "Generate", "Generate", true, false, false, true, 760, 1760, 1040, 1880));
                    break;
                case FLOW_UPLOADING:
                    els.add(el("prompt_box", "EditText", "Prompt", "", true, true, false, true, 40, 1500, 1040, 1700));
                    els.add(el("upload_progress", "ProgressBar", "Uploading image...", "Uploading...", false, false, false, true, 40, 1300, 400, 1400));
                    els.add(el("generate_btn", "Button", "Generate", "Generate", true, false, false, true, 760, 1760, 1040, 1880));
                    break;
                case PICKER_PHOTOS:
                    els.add(elWithHint("picker_search", "EditText", "Search Google Photos", "", "Search Google Photos", true, true, false, true, 40, 100, 900, 220));
                    els.add(el("picker_more_options", "ImageButton", "More options", "", true, false, false, true, 920, 100, 1040, 220));
                    els.add(el("tab_photos", "Button", "Photos", "Photos", true, false, false, true, 40, 250, 500, 360));
                    els.add(el("tab_collections", "Button", "Collections", "Collections", true, false, false, true, 540, 250, 1040, 360));
                    if (scenario == PickerScenario.VISUAL_ONLY_GRID) {
                        // Zero filenames exposed in accessibility text!
                        els.add(el("picker_tile_1", "ImageView", "Photo taken today", "", true, false, false, true, 10, 400, 350, 740));
                        els.add(el("picker_tile_2", "ImageView", "Photo taken today", "", true, false, false, true, 365, 400, 705, 740));
                        els.add(el("picker_tile_3", "ImageView", "Photo taken today", "", true, false, false, true, 720, 400, 1060, 740));
                    } else if (scenario == PickerScenario.DELAYED_VISIBILITY_THEN_FOUND) {
                        if (pickerOpenCount == 1) {
                            els.add(el("unrelated_1", "ImageView", "IMG_PERSONAL_1.jpg", "", true, false, false, true, 10, 400, 350, 740));
                        } else {
                            els.add(el("scene_1_exact_card", "ImageView", "JARVIS_Flow_Scene_0001.png", "", true, false, false, true, 365, 400, 705, 740));
                        }
                    } else if (scenario == PickerScenario.DUPLICATE_PHOTOS_RESOLVED_BY_DOCUI) {
                        els.add(el("dup_card_1", "ImageView", "JARVIS_Flow_Scene_0001.png", "", true, false, false, true, 10, 400, 350, 740));
                        els.add(el("dup_card_2", "ImageView", "JARVIS_Flow_Scene_0001.png", "", true, false, false, true, 365, 400, 705, 740));
                    } else if (scenario == PickerScenario.EXACT_METADATA_MATCH
                        || scenario == PickerScenario.WRONG_ATTACHMENT_THEN_CORRECT
                        || scenario == PickerScenario.RESUME_AT_COMPOSER
                        || scenario == PickerScenario.FOUR_SCENES_EXACT) {
                        els.add(el("unrelated_1", "ImageView", "personal_cat.jpg", "", true, false, false, true, 10, 400, 350, 740));
                        String exactName = String.format(Locale.US, "JARVIS_Flow_Scene_%04d.png", activeScene);
                        els.add(el("scene_" + activeScene + "_exact_card", "ImageView", exactName, "", true, false, false, true, 365, 400, 705, 740));
                    } else {
                        els.add(el("unrelated_1", "ImageView", "personal_photo.jpg", "", true, false, false, true, 10, 400, 350, 740));
                    }
                    break;
                case PICKER_COLLECTIONS:
                    els.add(el("picker_more_options", "ImageButton", "More options", "", true, false, false, true, 920, 100, 1040, 220));
                    els.add(el("tab_photos", "Button", "Photos", "Photos", true, false, false, true, 40, 250, 500, 360));
                    els.add(el("tab_collections", "Button", "Collections", "Collections", true, false, false, true, 540, 250, 1040, 360));
                    els.add(el("album_camera", "TextView", "Camera", "Camera", true, false, false, true, 40, 420, 500, 760));
                    if (scenario == PickerScenario.COLLECTIONS_ALBUM) {
                        els.add(el("album_jarvis_flow", "TextView", "JARVIS_Flow", "JARVIS_Flow", true, false, false, true, 540, 420, 1040, 760));
                    }
                    break;
                case PICKER_ALBUM:
                    els.add(el("album_header", "TextView", "JARVIS_Flow", "JARVIS_Flow", false, false, false, true, 100, 120, 700, 200));
                    els.add(el("album_scene_1_exact", "ImageView", "JARVIS_Flow_Scene_0001.png", "", true, false, false, true, 40, 400, 360, 740));
                    break;
                case PICKER_OVERFLOW_MENU:
                    if (scenario == PickerScenario.DOCUMENTS_UI_EXACT_PATH
                        || scenario == PickerScenario.DUPLICATE_PHOTOS_RESOLVED_BY_DOCUI) {
                        els.add(el("menu_browse", "TextView", "Browse", "Browse", true, false, false, true, 500, 220, 1020, 340));
                    } else {
                        els.add(el("menu_cloud", "TextView", "Cloud media app", "Cloud media app", true, false, false, true, 500, 220, 1020, 340));
                    }
                    break;
                case PICKER_SEARCH_RESULTS:
                    els.add(elWithHint("picker_search", "EditText", "Search Google Photos", "JARVIS_Flow_Scene_0001.png", "Search Google Photos", true, true, false, true, 40, 100, 900, 220));
                    els.add(el("unrelated_search_result_0", "ImageView", "Beach Sunset.jpg", "", true, false, false, true, 10, 400, 350, 740));
                    if (scenario == PickerScenario.SEARCH_EXACT_HIT) {
                        els.add(el("search_exact_scene_1", "ImageView", "JARVIS_Flow_Scene_0001.png", "", true, false, false, true, 365, 400, 705, 740));
                    }
                    break;
                case DOC_ROOT:
                    els.add(el("doc_folder_pictures", "TextView", "Pictures", "Pictures", true, false, false, true, 40, 400, 900, 520));
                    break;
                case DOC_PICTURES:
                    els.add(el("doc_folder_jarvis_flow", "TextView", "JARVIS_Flow", "JARVIS_Flow", true, false, false, true, 40, 400, 900, 520));
                    break;
                case DOC_JARVIS_FLOW:
                    els.add(el("doc_folder_proj", "TextView",
                        scenario == PickerScenario.DUPLICATE_PHOTOS_RESOLVED_BY_DOCUI ? "proj-dup-resolve" : "proj-docui-01",
                        scenario == PickerScenario.DUPLICATE_PHOTOS_RESOLVED_BY_DOCUI ? "proj-dup-resolve" : "proj-docui-01",
                        true, false, false, true, 40, 400, 900, 520));
                    break;
                case DOC_PROJECT:
                    els.add(el("doc_exact_scene_1", "TextView", "JARVIS_Flow_Scene_0001.png", "JARVIS_Flow_Scene_0001.png", true, false, false, true, 40, 400, 900, 520));
                    break;
                case FLOW_GENERATING:
                    els.add(el("gen_spinner", "TextView", "Generating video...", "Generating video...", false, false, false, true, 100, 800, 900, 950));
                    break;
                case FLOW_VIDEO_READY:
                    els.add(el("video_preview", "VideoView", "Video ready", "Video ready", false, false, false, true, 80, 400, 1000, 1200));
                    els.add(el("download_btn", "Button", "Download", "Download", true, false, false, true, 400, 1500, 700, 1620));
                    break;
            }
            return els;
        }

        @Override
        public ActionOutcome findFlowPickerVisualThumbnail(
            String expectedImagePath, String expectedImageSha256, int sceneNumber, String expectedDisplayName
        ) {
            if (scenario == PickerScenario.VISUAL_ONLY_GRID && screen == Screen.PICKER_PHOTOS) {
                UiElementInfo matched = el("picker_tile_2", "ImageView", "Photo taken today", "", true, false, false, true, 365, 400, 705, 740);
                return ActionOutcome.inspection("VISUAL_MATCH score=0.96", JarvisAccessibilityService.PKG_GOOGLE_PHOTOPICKER,
                    Collections.singletonList(matched));
            }
            return ActionOutcome.error("ELEMENT_NOT_FOUND", "NO_MATCH", getVerifiedPackage("file_picker"));
        }

        @Override
        public ActionOutcome verifyFlowAttachmentVisualMatch(
            String expectedImagePath, String expectedImageSha256
        ) {
            if (wrongImageAttached) {
                return ActionOutcome.error("ELEMENT_NOT_FOUND", "WRONG_IMAGE_MISMATCH (best=0.31 < 0.72)", JarvisAccessibilityService.PKG_GOOGLE_FLOW);
            }
            return ActionOutcome.success("MATCH (score=0.95)", JarvisAccessibilityService.PKG_GOOGLE_FLOW);
        }

        @Override
        public ActionOutcome setText(String viewId, String contentDesc, String text, String inputText, String targetAlias) {
            if ("prompt_box".equals(viewId)) {
                enteredPrompt = inputText;
                enteredPrompts.add(inputText);
                return ActionOutcome.success("prompt_set", JarvisAccessibilityService.PKG_GOOGLE_FLOW);
            }
            if ("picker_search".equals(viewId)) {
                searchQueryCount++;
                screen = Screen.PICKER_SEARCH_RESULTS;
                seq.incrementAndGet();
                return ActionOutcome.success("search_set", JarvisAccessibilityService.PKG_GOOGLE_PHOTOPICKER);
            }
            return ActionOutcome.error("ELEMENT_NOT_FOUND", "no editable", "");
        }

        @Override
        public ActionOutcome click(String viewId, String contentDesc, String text, String targetAlias) {
            clickedIds.add(viewId != null ? viewId : "");
            clickedLabels.add(text != null && !text.isEmpty() ? text : (contentDesc != null ? contentDesc : viewId));
            seq.incrementAndGet();

            if ("add_media_btn".equals(viewId)) {
                pickerOpenCount++;
                screen = Screen.PICKER_PHOTOS;
                return ActionOutcome.success("opened_picker", JarvisAccessibilityService.PKG_GOOGLE_PHOTOPICKER);
            }
            if ("tab_collections".equals(viewId)) {
                screen = Screen.PICKER_COLLECTIONS;
                return ActionOutcome.success("collections", JarvisAccessibilityService.PKG_GOOGLE_PHOTOPICKER);
            }
            if ("album_jarvis_flow".equals(viewId)) {
                screen = Screen.PICKER_ALBUM;
                return ActionOutcome.success("album", JarvisAccessibilityService.PKG_GOOGLE_PHOTOPICKER);
            }
            if ("picker_more_options".equals(viewId)) {
                screen = Screen.PICKER_OVERFLOW_MENU;
                return ActionOutcome.success("menu", JarvisAccessibilityService.PKG_GOOGLE_PHOTOPICKER);
            }
            if ("menu_browse".equals(viewId)) {
                screen = Screen.DOC_ROOT;
                return ActionOutcome.success("doc_root", JarvisAccessibilityService.PKG_DOCUMENTS_UI_GOOGLE);
            }
            if ("doc_folder_pictures".equals(viewId)) {
                screen = Screen.DOC_PICTURES;
                return ActionOutcome.success("pictures", JarvisAccessibilityService.PKG_DOCUMENTS_UI_GOOGLE);
            }
            if ("doc_folder_jarvis_flow".equals(viewId)) {
                screen = Screen.DOC_JARVIS_FLOW;
                return ActionOutcome.success("jarvis_flow", JarvisAccessibilityService.PKG_DOCUMENTS_UI_GOOGLE);
            }
            if ("doc_folder_proj".equals(viewId)) {
                screen = Screen.DOC_PROJECT;
                return ActionOutcome.success("proj", JarvisAccessibilityService.PKG_DOCUMENTS_UI_GOOGLE);
            }
            if ("picker_search".equals(viewId)) {
                return ActionOutcome.success("search_focused", JarvisAccessibilityService.PKG_GOOGLE_PHOTOPICKER);
            }
            if ("remove_attached_image".equals(viewId)) {
                hasAttachedImage = false;
                wrongImageAttached = false;
                return ActionOutcome.success("removed", JarvisAccessibilityService.PKG_GOOGLE_FLOW);
            }
            if (viewId.startsWith("picker_tile_") || viewId.endsWith("_exact_card")
                || viewId.equals("album_scene_1_exact") || viewId.equals("doc_exact_scene_1")
                || viewId.equals("search_exact_scene_1")) {
                selectedPickerTiles.add(viewId);
                hasAttachedImage = true;
                if (scenario == PickerScenario.WRONG_ATTACHMENT_THEN_CORRECT && pickerOpenCount == 1) {
                    wrongImageAttached = true;
                } else {
                    wrongImageAttached = false;
                }
                uploadTicksRemaining = 1;
                screen = Screen.FLOW_UPLOADING;
                return ActionOutcome.success("selected", JarvisAccessibilityService.PKG_GOOGLE_PHOTOPICKER);
            }
            if ("generate_btn".equals(viewId)) {
                if (screen == Screen.FLOW_UPLOADING) {
                    clickedGenerateWhileUploading = true;
                }
                genTicksRemaining = 1;
                screen = Screen.FLOW_GENERATING;
                return ActionOutcome.success("generating", JarvisAccessibilityService.PKG_GOOGLE_FLOW);
            }
            if ("download_btn".equals(viewId)) {
                activeScene++;
                hasAttachedImage = false;
                enteredPrompt = "";
                screen = Screen.FLOW_COMPOSER;
                return ActionOutcome.success("downloading", JarvisAccessibilityService.PKG_GOOGLE_FLOW);
            }
            return ActionOutcome.error("ELEMENT_NOT_FOUND", "unknown viewId " + viewId, "");
        }

        @Override public ActionOutcome scroll(String direction, String targetAlias) {
            seq.incrementAndGet();
            return ActionOutcome.success("scrolled", getVerifiedPackage(targetAlias));
        }

        @Override public ActionOutcome swipe(String direction, String targetAlias) {
            seq.incrementAndGet();
            return ActionOutcome.success("swiped", getVerifiedPackage(targetAlias));
        }

        @Override public ActionOutcome goBack(String targetAlias) {
            seq.incrementAndGet();
            if (screen == Screen.PICKER_OVERFLOW_MENU) {
                screen = Screen.PICKER_PHOTOS;
            } else if (screen.name().startsWith("PICKER_") || screen.name().startsWith("DOC_")) {
                screen = Screen.FLOW_COMPOSER;
            }
            return ActionOutcome.success("back", getVerifiedPackage(targetAlias));
        }

        @Override public ActionOutcome tapAt(float x, float y, String targetAlias) {
            return ActionOutcome.success("tap", getVerifiedPackage(targetAlias));
        }

        @Override public ActionOutcome captureVisibleResponse(String targetAlias) {
            return ActionOutcome.error("UNSUPPORTED", "", "");
        }
    }
}
