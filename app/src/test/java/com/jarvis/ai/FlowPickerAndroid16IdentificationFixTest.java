package com.jarvis.ai;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.jarvis.ai.ArtifactVerifier.ImageProbeResult;
import com.jarvis.ai.ArtifactVerifier.VideoProbeResult;
import com.jarvis.ai.AutomationDriver.ActionOutcome;
import com.jarvis.ai.AutomationDriver.UiElementInfo;
import com.jarvis.ai.FlowPickerVisualMatcher.CandidateThumbnail;
import com.jarvis.ai.FlowPickerVisualMatcher.ImageSignature;
import com.jarvis.ai.FlowPickerVisualMatcher.MatchResult;
import com.jarvis.ai.GoogleFlowClipImportService.ImportResult;
import com.jarvis.ai.GoogleFlowImageHandoff.FolderInventoryResult;
import com.jarvis.ai.GoogleFlowImageHandoff.PublishResult;
import com.jarvis.ai.MediaPermissionHelper.MediaPermissionController;
import com.jarvis.ai.MediaPermissionHelper.PermissionStatus;
import com.jarvis.ai.TaskModels.LiveDiagnostics;
import com.jarvis.ai.TaskModels.StepOutcome;
import com.jarvis.ai.UiCheckHelper.PickerTab;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

/**
 * Regression suite for Step 7 Google Flow Android 16 Photo Picker identification & selection fixes:
 * - Single-thumbnail verified project folder + independent MediaStore inventory confirmation
 * - Safety: NEVER auto-select a single thumbnail from an unverified folder, Photos root, or mismatched inventory
 * - Timestamp accessibility labels ("Photo taken on 20 Dec 2026 8:45 pm") and unlabeled clickable tiles
 * - Crop-aware 16:9 -> square visual matching & JPEG-fallback multi-reference support
 * - Screenshot-based single-thumbnail bounds detection
 * - UNKNOWN picker tab/screen recovery inside verified project folder
 * - Coordinate gesture fallback using verified thumbnail bounds
 * - Reconciled attachment diagnostics (no PRESENT_THUMBNAIL vs MISSING_ATTACHMENT contradiction)
 * - End-to-end Scene 1 -> 2 -> 3 -> 4 completion with zero duration control changes
 */
public class FlowPickerAndroid16IdentificationFixTest {

    @Rule
    public TemporaryFolder tempFolder = new TemporaryFolder();

    private static UiElementInfo el(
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
    // 1. "Photo taken on 20 Dec 2026 8:45 pm" + unlabeled tiles
    // -------------------------------------------------------------------------
    @Test
    public void extractPickerThumbnailCandidates_supportsPhotoTakenOnAndUnlabeledTiles() {
        assertTrue(UiCheckHelper.isPhotoTakenAccessibilityLabel("Photo taken on 20 Dec 2026 8:45 pm"));
        assertTrue(UiCheckHelper.isPhotoTakenAccessibilityLabel("Image taken on Dec 20, 2026, 8:45 PM"));
        assertFalse(UiCheckHelper.isPhotoTakenAccessibilityLabel("Navigate up"));

        List<UiElementInfo> nodes = Arrays.asList(
            el("com.google.android.photopicker:id/back", "android.widget.ImageButton",
                "Navigate back", "", "", true, false, false, true, 16, 48, 128, 160),
            el("", "android.widget.TextView", "", "proj_a16", "", false, false, false, true, 160, 64, 520, 140),
            // Non-clickable ImageView with ONLY timestamp label (no filename)
            el("", "android.view.View", "Photo taken on 20 Dec 2026 8:45 pm", "", "",
                false, false, false, true, 16, 360, 356, 700),
            // Bottom action bar (must be excluded)
            el("com.google.android.photopicker:id/done", "android.widget.Button", "Done", "Done", "",
                true, false, false, true, 780, 2180, 1040, 2300)
        );
        List<UiElementInfo> tiles = UiCheckHelper.extractPickerThumbnailCandidates(nodes);
        assertEquals(1, tiles.size());
        assertEquals("Photo taken on 20 Dec 2026 8:45 pm", tiles.get(0).contentDesc);

        // Completely unlabeled Compose clickable tile must also be detected.
        List<UiElementInfo> unlabeledNodes = Arrays.asList(
            el("back", "android.widget.ImageButton", "Navigate up", "", "", true, false, false, true, 16, 48, 128, 160),
            el("", "android.view.View", "", "", "", true, false, false, true, 16, 360, 356, 700),
            el("done", "android.widget.Button", "Done", "Done", "", true, false, false, true, 780, 2180, 1040, 2300)
        );
        assertEquals(1, UiCheckHelper.extractPickerThumbnailCandidates(unlabeledNodes).size());
    }

    // -------------------------------------------------------------------------
    // 2. Project-folder classification with normalized folder name & Navigate back
    // -------------------------------------------------------------------------
    @Test
    public void detectPickerCurrentTab_recognizesNormalizedProjectFolderScreen() {
        List<UiElementInfo> folderScreen = Arrays.asList(
            el("", "android.widget.ImageButton", "Navigate back", "", "", true, false, false, true, 16, 48, 128, 160),
            el("", "android.widget.TextView", "", "proj a16 test", "", false, false, false, true, 160, 80, 620, 150),
            el("", "android.view.View", "Photo taken on 20 Dec 2026 8:45 pm", "", "", true, false, false, true, 16, 360, 356, 700),
            el("", "android.widget.Button", "Done", "Done", "", true, false, false, true, 780, 2180, 1040, 2300)
        );
        assertEquals(PickerTab.PROJECT_FOLDER, UiCheckHelper.detectPickerCurrentTab(
            folderScreen, JarvisAccessibilityService.PKG_GOOGLE_PHOTOPICKER, "proj_a16_test"
        ));
    }

    // -------------------------------------------------------------------------
    // 3. Crop-aware 16:9 -> square thumbnail matching & JPEG-fallback multi-ref
    // -------------------------------------------------------------------------
    @Test
    public void cropAwarePickerMatcher_matchesSquareCropOf16x9Image_andRejectsWrongOrFlat() {
        int w = 160, h = 90;
        int[] wide = makeDistinctScenePixels(w, h, 0);
        // Center-square crop of the 16:9 image (simulating Android 16 Photo Picker 1:1 grid tile)
        int side = 90;
        int cropX = (w - side) / 2;
        int[] squareCrop = new int[side * side];
        for (int y = 0; y < side; y++) {
            System.arraycopy(wide, y * w + cropX, squareCrop, y * side, side);
        }
        // Mild JPEG-like quantization noise on the square tile
        for (int i = 0; i < squareCrop.length; i++) {
            int p = squareCrop[i];
            int r = Math.min(255, ((p >>> 16) & 0xFF) + ((i % 7) - 3) * 2);
            int g = Math.min(255, ((p >>> 8) & 0xFF) + ((i % 5) - 2) * 2);
            int b = Math.min(255, (p & 0xFF) + ((i % 3) - 1) * 2);
            r = Math.max(0, r); g = Math.max(0, g); b = Math.max(0, b);
            squareCrop[i] = 0xFF000000 | (r << 16) | (g << 8) | b;
        }

        List<ImageSignature> refs = FlowPickerVisualMatcher.buildComposerReferenceSignatures(wide, w, h);
        StringBuilder variant = new StringBuilder();
        double score = FlowPickerVisualMatcher.bestPickerThumbnailSimilarity(refs, squareCrop, side, side, variant);
        assertTrue("Cropped 16:9->square tile should match strongly, got " + score,
            score >= FlowPickerVisualMatcher.PICKER_CROP_MIN_CONFIDENCE);

        // Unrelated scene must NOT match
        int[] wrong = makeDistinctScenePixels(side, side, 1);
        double wrongScore = FlowPickerVisualMatcher.bestPickerThumbnailSimilarity(refs, wrong, side, side, variant);
        assertTrue("Wrong image must score low, got " + wrongScore,
            wrongScore < FlowPickerVisualMatcher.PICKER_CROP_MIN_CONFIDENCE);

        // Flat uniform tile must score 0
        int[] flat = new int[side * side];
        Arrays.fill(flat, 0xFF333333);
        UiElementInfo tile = el("", "android.widget.ImageView", "", "", "", true, false, false, true, 16, 360, 356, 700);
        MatchResult flatRes = FlowPickerVisualMatcher.findUniquePickerThumbnailMatch(
            Collections.singletonList(new CandidateThumbnail(tile,
                FlowPickerVisualMatcher.computeSignature(flat, side, side))),
            refs, FlowPickerVisualMatcher.PICKER_CROP_MIN_CONFIDENCE, FlowPickerVisualMatcher.DEFAULT_MIN_MARGIN
        );
        assertFalse("Flat placeholder tile must never match", flatRes.matched);
    }

    // -------------------------------------------------------------------------
    // 4. Screenshot-based single-thumbnail bounds detection
    // -------------------------------------------------------------------------
    @Test
    public void detectSingleThumbnailGridBounds_findsIsolatedTileAndRejectsEmptyOrMultiple() {
        int sw = 300, sh = 600;
        int[] screen = new int[sw * sh];
        Arrays.fill(screen, 0xFF101010); // dark picker background
        // Empty screen -> null
        assertNull(FlowPickerVisualMatcher.detectSingleThumbnailGridBounds(screen, sw, sh));

        // Add exactly one colorful 96x96 thumbnail inside grid region (y: 120..216, x: 12..108)
        for (int y = 120; y < 216; y++) {
            for (int x = 12; x < 108; x++) {
                screen[y * sw + x] = 0xFF000000 | (((x * 2) & 0xFF) << 16) | (((y * 2) & 0xFF) << 8) | 0xA0;
            }
        }
        int[] box = FlowPickerVisualMatcher.detectSingleThumbnailGridBounds(screen, sw, sh);
        assertNotNull("Single visible tile should be detected", box);
        assertTrue(box[2] > box[0] && box[3] > box[1]);

        // Add a second distinct tile -> must return null (ambiguous!)
        for (int y = 120; y < 216; y++) {
            for (int x = 160; x < 256; x++) {
                screen[y * sw + x] = 0xFF00CC55;
            }
        }
        assertNull("Two visible tiles must not be treated as a single isolated tile",
            FlowPickerVisualMatcher.detectSingleThumbnailGridBounds(screen, sw, sh));
    }

    // -------------------------------------------------------------------------
    // 5. Verified project folder w/ 1 thumbnail & confirmed inventory auto-selects
    //    (even when visual hash is unavailable / low AND header reverts to UNKNOWN),
    //    uses coordinate tap fallback when a11y click fails!
    // -------------------------------------------------------------------------
    @Test
    public void verifiedSingleThumbnailProjectFolder_autoSelectsAndUsesCoordinateTapFallback() {
        List<UiElementInfo> folderScreenWithoutHeader = Arrays.asList(
            el("", "android.widget.ImageButton", "Navigate back", "", "", true, false, false, true, 16, 48, 128, 160),
            el("", "android.view.View", "Photo taken on 20 Dec 2026 8:45 pm", "", "",
                false, false, false, true, 16, 360, 356, 700),
            el("", "android.widget.Button", "Done", "Done", "", true, false, false, true, 780, 2180, 1040, 2300)
        );
        List<UiElementInfo> albumListScreen = Arrays.asList(
            el("", "android.widget.ImageButton", "Navigate up", "", "", true, false, false, true, 16, 48, 128, 160),
            el("", "android.widget.TextView", "", "From this device", "", false, false, false, true, 160, 64, 620, 140),
            el("folder_proj", "android.view.View", "proj_a16", "proj_a16", "", true, false, false, true, 24, 300, 1040, 460)
        );

        final int[] screenIdx = {0};
        final boolean[] tapCalled = {false};
        AutomationDriver fakeDriver = new BaseTestDriver() {
            @Override public ActionOutcome inspectScreen(String targetApp) {
                return ActionOutcome.inspection("ok", JarvisAccessibilityService.PKG_GOOGLE_PHOTOPICKER,
                    screenIdx[0] == 0 ? albumListScreen : folderScreenWithoutHeader);
            }
            @Override public ActionOutcome click(String viewId, String contentDesc, String text, String targetApp) {
                if ("folder_proj".equals(viewId)) {
                    screenIdx[0] = 1;
                    return ActionOutcome.success("opened", JarvisAccessibilityService.PKG_GOOGLE_PHOTOPICKER);
                }
                // Simulate a11y click failing on timestamp-labeled Compose tile -> must fall back to tapAt!
                return ActionOutcome.error("ACTION_FAILED", "Compose tile not a11y-clickable", targetApp);
            }
            @Override public ActionOutcome tapAt(float x, float y, String targetApp) {
                tapCalled[0] = (x >= 16 && x <= 356 && y >= 360 && y <= 700);
                return ActionOutcome.success("tapped", JarvisAccessibilityService.PKG_GOOGLE_PHOTOPICKER);
            }
            @Override public ActionOutcome findFlowPickerVisualThumbnail(
                String path, String sha, String fallbackRef, int scene, String displayName
            ) {
                return ActionOutcome.error("ELEMENT_NOT_FOUND",
                    "LOW_CONFIDENCE (best=0.310 < 0.740, candidates=1, ref=SOURCE+JPEG_FALLBACK, bounds=16,360,356,700)",
                    JarvisAccessibilityService.PKG_GOOGLE_PHOTOPICKER);
            }
        };

        FolderInventoryResult verifiedInv = new FolderInventoryResult(
            true, "Pictures/JARVIS_Flow/proj_a16", "proj_a16", 1, 1,
            "JARVIS_Flow_Scene_0001.jpg", "content://media/external/images/media/42", 42L,
            2048, 1152, "VERIFIED_SINGLE_CANONICAL_IMAGE", "Verified single canonical file."
        );
        FlowPhotoPickerNavigator nav = new FlowPhotoPickerNavigator(fakeDriver, 10L, 400L);
        FlowPhotoPickerNavigator.PickAttemptResult res = nav.locateExactSceneImage(
            ActionOutcome.inspection("ok", JarvisAccessibilityService.PKG_GOOGLE_PHOTOPICKER, albumListScreen),
            1, "JARVIS_Flow_Scene_0001.jpg", "proj_a16", "/tmp/scene1.webp", "abc",
            "content://media/external/images/media/42", verifiedInv, null
        );
        assertTrue("Verified single thumbnail in project folder must be selected", res.found);
        assertEquals("VERIFIED_SINGLE_THUMBNAIL_PROJECT_FOLDER_INVENTORY", res.matchMethod);
        assertEquals("PROJECT_FOLDER", res.pickerTab);
        assertEquals("PROJECT_FOLDER", res.actualPickerScreen);
        assertEquals("IN_PROJECT_FOLDER", res.folderNavigationStatus);
        assertEquals("JARVIS_Flow/proj_a16", res.folderIdentity);
        assertTrue(res.expectedMediaStoreInventory.contains("VERIFIED_SINGLE_CANONICAL_IMAGE"));
        assertEquals("16,360,356,700", res.thumbnailBounds);
        assertEquals("0.310", res.visualMatchScore);
        assertTrue(res.selectionEvidence.contains("VISIBLE_TILES=1"));

        ActionOutcome clicked = nav.clickPickerElement(res.element, res.latestPickerScreen.elements);
        assertTrue(clicked.ok);
        assertTrue("Must fall back to coordinate tap inside verified thumbnail bounds", tapCalled[0]);
        assertTrue(nav.getLastClickResult().startsWith("COORDINATE_TAP_OK"));
    }

    // -------------------------------------------------------------------------
    // 6. Safety: NEVER auto-select a single thumbnail from an unverified folder
    //    or Photos root, or when MediaStore inventory reports >1 image.
    // -------------------------------------------------------------------------
    @Test
    public void unverifiedFolderOrMultipleInventory_neverAutoSelectsSingleThumbnail() {
        List<UiElementInfo> photosRootOneTile = Arrays.asList(
            el("", "android.widget.TextView", "", "Photos", "", true, false, false, true, 120, 120, 320, 190),
            el("", "android.view.View", "Photo taken on 20 Dec 2026 8:45 pm", "", "",
                true, false, false, true, 16, 360, 356, 700),
            el("", "android.widget.Button", "Done", "Done", "", true, false, false, true, 780, 2180, 1040, 2300)
        );
        AutomationDriver noMatchDriver = new BaseTestDriver() {
            @Override public ActionOutcome inspectScreen(String targetApp) {
                return ActionOutcome.inspection("ok", JarvisAccessibilityService.PKG_GOOGLE_PHOTOPICKER, photosRootOneTile);
            }
            @Override public ActionOutcome findFlowPickerVisualThumbnail(
                String path, String sha, String fallbackRef, int scene, String displayName
            ) {
                return ActionOutcome.error("ELEMENT_NOT_FOUND", "LOW_CONFIDENCE (best=0.200 < 0.740)",
                    JarvisAccessibilityService.PKG_GOOGLE_PHOTOPICKER);
            }
        };

        FolderInventoryResult verifiedInv = new FolderInventoryResult(
            true, "Pictures/JARVIS_Flow/proj_a16", "proj_a16", 1, 1,
            "JARVIS_Flow_Scene_0001.jpg", "content://media/external/images/media/42", 42L,
            2048, 1152, "VERIFIED_SINGLE_CANONICAL_IMAGE", "Verified"
        );
        FlowPhotoPickerNavigator nav = new FlowPhotoPickerNavigator(noMatchDriver, 10L, 250L);
        FlowPhotoPickerNavigator.PickAttemptResult res = nav.locateExactSceneImage(
            ActionOutcome.inspection("ok", JarvisAccessibilityService.PKG_GOOGLE_PHOTOPICKER, photosRootOneTile),
            1, "JARVIS_Flow_Scene_0001.jpg", "proj_a16", "/tmp/scene1.webp", "abc", "", verifiedInv, null
        );
        assertFalse("MUST NEVER auto-select a single thumbnail from Photos root!", res.found);

        // Inside a verified project folder, but MediaStore inventory reports 2 images -> must NOT auto-select!
        List<UiElementInfo> projScreen = Arrays.asList(
            el("", "android.widget.ImageButton", "Navigate back", "", "", true, false, false, true, 16, 48, 128, 160),
            el("", "android.widget.TextView", "", "proj_a16", "", false, false, false, true, 160, 64, 520, 140),
            el("", "android.view.View", "Photo taken on 20 Dec 2026 8:45 pm", "", "",
                true, false, false, true, 16, 360, 356, 700),
            el("", "android.widget.Button", "Done", "Done", "", true, false, false, true, 780, 2180, 1040, 2300)
        );
        AutomationDriver projDriver = new BaseTestDriver() {
            @Override public ActionOutcome inspectScreen(String targetApp) {
                return ActionOutcome.inspection("ok", JarvisAccessibilityService.PKG_GOOGLE_PHOTOPICKER, projScreen);
            }
            @Override public ActionOutcome findFlowPickerVisualThumbnail(String p, String s, String f, int sc, String n) {
                return ActionOutcome.error("ELEMENT_NOT_FOUND", "LOW_CONFIDENCE (best=0.200 < 0.740)",
                    JarvisAccessibilityService.PKG_GOOGLE_PHOTOPICKER);
            }
        };
        FolderInventoryResult multiInv = new FolderInventoryResult(
            false, "Pictures/JARVIS_Flow/proj_a16", "proj_a16", 2, 1,
            "JARVIS_Flow_Scene_0001.jpg", "content://media/external/images/media/42", 42L,
            2048, 1152, "MULTIPLE_IMAGES_IN_FOLDER", "2 images present"
        );
        FlowPhotoPickerNavigator projNav = new FlowPhotoPickerNavigator(projDriver, 10L, 250L);
        FlowPhotoPickerNavigator.PickAttemptResult resMulti = projNav.locateExactSceneImage(
            ActionOutcome.inspection("ok", JarvisAccessibilityService.PKG_GOOGLE_PHOTOPICKER, projScreen),
            1, "JARVIS_Flow_Scene_0001.jpg", "proj_a16", "/tmp/scene1.webp", "abc", "", multiInv, null
        );
        assertFalse("MUST NOT auto-select single visible tile when MediaStore inventory has 2 images", resMulti.found);
    }

    // -------------------------------------------------------------------------
    // 7. LiveDiagnostics round-trip + Attachment contradiction reconciliation
    // -------------------------------------------------------------------------
    @Test
    public void liveDiagnostics_roundTripsNewPickerAndAttachmentFields() {
        LiveDiagnostics src = new LiveDiagnostics();
        src.folderIdentity = "JARVIS_Flow/proj_a16";
        src.expectedMediaStoreInventory = "VERIFIED_SINGLE_CANONICAL_IMAGE (total=1, matching=1)";
        src.thumbnailBounds = "16,360,356,700";
        src.visualMatchScore = "0.864";
        src.selectionEvidence = "FOLDER=JARVIS_Flow/proj_a16;VISIBLE_TILES=1";
        src.clickResult = "COORDINATE_TAP_OK (186,530)";
        src.actualAttachmentPresence = "PRESENT_VERIFIED";
        src.actualAttachmentConfirmation = "CONFIRMED_IN_COMPOSER";

        LiveDiagnostics copy = src.copy();
        assertEquals(src.folderIdentity, copy.folderIdentity);
        assertEquals(src.expectedMediaStoreInventory, copy.expectedMediaStoreInventory);
        assertEquals(src.thumbnailBounds, copy.thumbnailBounds);
        assertEquals(src.visualMatchScore, copy.visualMatchScore);
        assertEquals(src.selectionEvidence, copy.selectionEvidence);
        assertEquals(src.clickResult, copy.clickResult);
        assertEquals(src.actualAttachmentConfirmation, copy.actualAttachmentConfirmation);

        LiveDiagnostics parsed = LiveDiagnostics.fromJson(src.toJson());
        assertEquals(src.folderIdentity, parsed.folderIdentity);
        assertEquals(src.expectedMediaStoreInventory, parsed.expectedMediaStoreInventory);
        assertEquals(src.thumbnailBounds, parsed.thumbnailBounds);
        assertEquals(src.visualMatchScore, parsed.visualMatchScore);
        assertEquals(src.selectionEvidence, parsed.selectionEvidence);
        assertEquals(src.clickResult, parsed.clickResult);
        assertEquals(src.actualAttachmentConfirmation, parsed.actualAttachmentConfirmation);
    }

    // -------------------------------------------------------------------------
    // 8. End-to-end 4-scene automation on Android 16 Photo Picker with
    //    FALLBACK_JPEG_INDEXED, timestamp-only labels, single-thumbnail verified
    //    project folder, no contradictory attachment diagnostics, no duration edits.
    // -------------------------------------------------------------------------
    @Test
    public void endToEndFourScenes_jpegFallbackAndSingleThumbnailProjectFolder_completesWithoutDurationEdits() throws Exception {
        String projectId = "proj-a16-e2e";
        ProjectRepository repo = createProject(projectId, 4);
        String folderSeg = GoogleFlowImageHandoff.sanitizeProjectFolderSegment(projectId);
        List<LiveDiagnostics> diags = new ArrayList<>();

        GoogleFlowStepAutomation.RichImageHandoffBridge handoff = new GoogleFlowStepAutomation.RichImageHandoffBridge() {
            @Override
            public android.net.Uri publishSceneImage(File source, int sceneNumber) {
                return null;
            }

            @Override
            public PublishResult publishSceneImageRich(File source, String pid, int sceneNumber, PublishResult prior) throws IOException {
                String sha = ProjectRepository.computeSha256Hex(source);
                String name = String.format(Locale.US, "JARVIS_Flow_Scene_%04d.jpg", sceneNumber);
                return new PublishResult(
                    null, "content://media/external/images/media/" + (100 + sceneNumber), 100L + sceneNumber,
                    name, "Pictures/JARVIS_Flow/" + folderSeg, folderSeg,
                    "image/jpeg", "image/webp", "image/jpeg",
                    source.length(), 2048, 1152,
                    sha, sha, sha, "content://media/external/images/media/" + (100 + sceneNumber),
                    true, true, true, false,
                    GoogleFlowImageHandoff.INDEX_FALLBACK_JPEG_INDEXED,
                    GoogleFlowImageHandoff.STATUS_REUSED_EXISTING,
                    "Reused JPEG fallback", System.currentTimeMillis()
                );
            }

            @Override
            public FolderInventoryResult inspectProjectFolderInventory(String pid, int sceneNumber, PublishResult expectedRecord) {
                String name = String.format(Locale.US, "JARVIS_Flow_Scene_%04d.jpg", sceneNumber);
                return new FolderInventoryResult(
                    true, "Pictures/JARVIS_Flow/" + folderSeg, folderSeg, 1, 1,
                    name, "content://media/external/images/media/" + (100 + sceneNumber),
                    100L + sceneNumber, 2048, 1152,
                    "VERIFIED_SINGLE_CANONICAL_IMAGE", "Verified single canonical JPEG fallback."
                );
            }
        };

        FourScenePickerDriver driver = new FourScenePickerDriver(folderSeg);
        GoogleFlowStepAutomation automation = new GoogleFlowStepAutomation(
            repo, driver, new ArtifactVerifier(new FakeMediaProbe()),
            grantedController(), handoff, new FakeClipImporter(repo, tempFolder.newFolder("clips-" + projectId)),
            120L, 600L, 600L, 10L, true
        );
        StepOutcome outcome = automation.execute(projectId, 0, d -> diags.add(d.copy()));
        assertEquals("Failed: " + outcome.waitingReason + " / " + outcome.detail,
            StepOutcome.Type.COMPLETED, outcome.type);

        assertEquals(4, repo.loadWorkflowArtifacts(projectId).optJSONArray("generatedClips").length());
        assertEquals(4, driver.enteredPrompts.size());
        assertFalse("Duration controls must never be touched", driver.durationTouched);
        assertTrue(diags.stream().anyMatch(d -> "PROJECT_FOLDER".equals(d.actualPickerScreen)));
        assertTrue(diags.stream().anyMatch(d -> d.expectedMediaStoreInventory.contains("VERIFIED_SINGLE_CANONICAL_IMAGE")));
        assertTrue(diags.stream().anyMatch(d -> "CONFIRMED_IN_COMPOSER".equals(d.actualAttachmentConfirmation)));
        // Never emit contradictory PRESENT_THUMBNAIL alongside MISSING_ATTACHMENT
        assertFalse("Diagnostics must never pair PRESENT_THUMBNAIL with MISSING_ATTACHMENT",
            diags.stream().anyMatch(d ->
                "PRESENT_THUMBNAIL".equals(d.actualAttachmentPresence)
                    && "MISSING_ATTACHMENT".equals(d.attachmentVerificationStatus)));
    }

    // =========================================================================
    // Helpers & Fakes
    // =========================================================================

    private static int[] makeDistinctScenePixels(int w, int h, int seed) {
        int[] px = new int[w * h];
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int r, g, b;
                if (seed == 0) {
                    r = (x * 255) / Math.max(1, w - 1);
                    g = (y * 255) / Math.max(1, h - 1);
                    b = ((x + y) % 32 < 16) ? 200 : 40;
                } else {
                    r = ((x < w / 2) ? 30 : 220);
                    g = 255 - (y * 255) / Math.max(1, h - 1);
                    b = (x * 200) / Math.max(1, w - 1);
                }
                px[y * w + x] = 0xFF000000 | (r << 16) | (g << 8) | b;
            }
        }
        return px;
    }

    private ProjectRepository createProject(String projectId, int sceneCount) throws Exception {
        File root = tempFolder.newFolder("jarvis-" + projectId);
        ProjectRepository repo = new ProjectRepository(root);
        repo.saveProject(projectId, "A16 Picker Test", "script", "voice.mp3", "audio/mpeg", new byte[]{1, 2, 3});
        JSONArray images = new JSONArray();
        JSONArray scenes = new JSONArray();
        JSONArray animPrompts = new JSONArray();
        for (int i = 1; i <= sceneCount; i++) {
            File img = repo.saveArtifactFromStream(projectId, "images", "scene_" + i + ".webp",
                new java.io.ByteArrayInputStream(("webp-scene-" + i).getBytes(StandardCharsets.UTF_8)));
            String sha = ProjectRepository.computeSha256Hex(img);
            String prompt = "Animate scene " + i + " smoothly in Sample 4 style.";
            images.put(new JSONObject()
                .put("sceneNumber", i)
                .put("relativePath", "artifacts/images/scene_" + i + ".webp")
                .put("filePath", img.getAbsolutePath())
                .put("sha256", sha)
                .put("width", 2048)
                .put("height", 1152)
                .put("mimeType", "image/webp")
                .put("status", "VERIFIED"));
            scenes.put(new JSONObject()
                .put("sceneNumber", i)
                .put("animationPrompt", prompt)
                .put("state", "PENDING"));
            animPrompts.put(prompt);
        }
        repo.updateWorkflowArtifacts(projectId, data -> {
            data.put("generatedImages", images);
            data.put("googleFlowScenes", scenes);
            data.put("chatgptAnimationPrompts", animPrompts);
            data.put("chatgptAnimationPromptsVerified", true);
            data.put("sceneCount", sceneCount);
        });
        return repo;
    }

    private static MediaPermissionController grantedController() {
        return new MediaPermissionController() {
            @Override public PermissionStatus checkStatus() { return PermissionStatus.FULL_GRANTED; }
            @Override public boolean requestPermission() { return true; }
        };
    }

    private static final class FakeMediaProbe implements ArtifactVerifier.MediaProbe {
        @Override public ImageProbeResult inspectImage(File file) {
            return new ImageProbeResult(true, 2048, 1152, "image/webp", "ok");
        }
        @Override public VideoProbeResult inspectVideo(File file) {
            return new VideoProbeResult(true, true, false, 5000L, 1280, 720, "video/mp4", "ok");
        }
    }

    private static final class FakeClipImporter implements GoogleFlowStepAutomation.ClipImportBridge {
        private final ProjectRepository repo;
        private final File clipDir;
        FakeClipImporter(ProjectRepository repo, File clipDir) { this.repo = repo; this.clipDir = clipDir; }
        @Override public MediaStoreVideoScanner.Baseline captureDownloadBaseline() {
            return new MediaStoreVideoScanner.Baseline(System.currentTimeMillis(), Collections.emptySet(), true);
        }
        @Override public ImportResult waitAndImport(String projectId, int sceneNumber, MediaStoreVideoScanner.Baseline baseline, long timeoutMs) {
            try {
                File f = repo.saveArtifactFromStream(projectId, "clips", "clip_" + sceneNumber + ".mp4",
                    new java.io.ByteArrayInputStream(("mp4-" + sceneNumber).getBytes(StandardCharsets.UTF_8)));
                String sha = ProjectRepository.computeSha256Hex(f);
                repo.updateWorkflowArtifacts(projectId, data -> {
                    JSONArray clips = data.optJSONArray("generatedClips");
                    if (clips == null) clips = new JSONArray();
                    clips.put(new JSONObject()
                        .put("sceneNumber", sceneNumber)
                        .put("relativePath", "artifacts/clips/clip_" + sceneNumber + ".mp4")
                        .put("filePath", f.getAbsolutePath())
                        .put("sha256", sha)
                        .put("durationMs", 5000L)
                        .put("width", 1280)
                        .put("height", 720)
                        .put("status", "VERIFIED"));
                    data.put("generatedClips", clips);
                });
                return GoogleFlowClipImportService.success("Imported", f, sha);
            } catch (Exception e) {
                return GoogleFlowClipImportService.failure("IMPORT_ERROR", e.getMessage());
            }
        }
    }

    private abstract static class BaseTestDriver implements AutomationDriver {
        @Override public boolean isAccessibilityRegistered() { return true; }
        @Override public boolean isAccessibilityConnected() { return true; }
        @Override public boolean launchApp(String targetAlias) { return true; }
        @Override public boolean launchUrl(String url, String targetAlias) { return false; }
        @Override public ActionOutcome waitForForeground(String targetAlias, long timeoutMs) {
            return inspectScreen(targetAlias);
        }
        @Override public ActionOutcome setText(String viewId, String contentDesc, String text, String inputText, String targetAlias) {
            return ActionOutcome.error("NO", "no", targetAlias);
        }
        @Override public ActionOutcome click(String viewId, String contentDesc, String text, String targetAlias) {
            return ActionOutcome.error("NO", "no", targetAlias);
        }
        @Override public ActionOutcome scroll(String direction, String targetAlias) {
            return ActionOutcome.success("ok", targetAlias);
        }
        @Override public ActionOutcome swipe(String direction, String targetAlias) {
            return ActionOutcome.success("ok", targetAlias);
        }
        @Override public ActionOutcome goBack(String targetAlias) {
            return ActionOutcome.success("ok", targetAlias);
        }
        @Override public ActionOutcome tapAt(float x, float y, String targetAlias) {
            return ActionOutcome.error("NO", "no", targetAlias);
        }
        @Override public ActionOutcome captureVisibleResponse(String targetAlias) {
            return ActionOutcome.error("NO", "no", targetAlias);
        }
        @Override public String getVerifiedPackage(String targetAlias) {
            return "file_picker".equals(targetAlias)
                ? JarvisAccessibilityService.PKG_GOOGLE_PHOTOPICKER
                : JarvisAccessibilityService.PKG_GOOGLE_FLOW;
        }
    }

    private static final class FourScenePickerDriver extends BaseTestDriver {
        private final String folderSeg;
        private int screen = 0; // 0=composer_empty, 1=picker_project_folder, 2=composer_attached, 3=generating, 4=video_ready
        private int sceneIdx = 1;
        private String promptText = "";
        boolean durationTouched = false;
        final List<String> enteredPrompts = new ArrayList<>();

        FourScenePickerDriver(String folderSeg) {
            this.folderSeg = folderSeg;
        }

        private String currentPkg() {
            return screen == 1
                ? JarvisAccessibilityService.PKG_GOOGLE_PHOTOPICKER
                : JarvisAccessibilityService.PKG_GOOGLE_FLOW;
        }

        private List<UiElementInfo> currentElements() {
            if (screen == 1) {
                return Arrays.asList(
                    el("", "android.widget.ImageButton", "Navigate back", "", "", true, false, false, true, 16, 48, 128, 160),
                    el("", "android.widget.TextView", "", folderSeg, "", false, false, false, true, 160, 64, 620, 140),
                    el("", "android.view.View", "Photo taken on 20 Dec 2026 8:45 pm", "", "",
                        false, false, false, true, 16, 360, 356, 700),
                    el("done", "android.widget.Button", "Done", "Done", "", true, false, false, true, 780, 2180, 1040, 2300)
                );
            }
            if (screen == 3) {
                return Collections.singletonList(
                    el("", "android.widget.TextView", "", "Generating video...", "", false, false, false, true, 100, 500, 900, 600)
                );
            }
            if (screen == 4) {
                return Arrays.asList(
                    el("video_preview", "android.view.View", "Generated video", "", "", true, false, false, true, 100, 300, 980, 900),
                    el("download_button", "android.widget.Button", "Download", "Download", "", true, false, false, true, 300, 1000, 780, 1120)
                );
            }
            List<UiElementInfo> list = new ArrayList<>();
            list.add(el("back_btn", "android.widget.ImageButton", "Navigate up", "", "", true, false, false, true, 16, 48, 128, 160));
            list.add(el("mode_video", "android.widget.Button", "Video", "Video", "", true, false, false, true, 40, 1800, 280, 1880));
            if (screen == 0) {
                list.add(el("", "android.widget.TextView", "", "No assets yet", "", false, false, false, true, 200, 800, 880, 900));
                list.add(el("add_media", "android.widget.Button", "Add media", "Add media", "", true, false, false, true, 40, 1920, 160, 2040));
            } else {
                list.add(el("attached_media_thumb", "android.widget.ImageView", "Attached image", "", "", true, false, false, true, 41, 1600, 245, 1804));
            }
            list.add(el("prompt_input", "android.widget.EditText", "", promptText, "Describe how to animate",
                true, true, false, true, 180, 1900, 920, 2100));
            list.add(el("generate_btn", "android.widget.Button", "Generate", "Generate", "",
                screen == 2 && !promptText.isEmpty(), false, false, screen == 2 && !promptText.isEmpty(), 930, 1950, 1050, 2070));
            return list;
        }

        @Override public ActionOutcome waitForForeground(String targetApp, long timeoutMs) {
            if ("file_picker".equals(targetApp) && screen == 1) {
                return ActionOutcome.inspection("ok", currentPkg(), currentElements());
            }
            if ("google_flow".equals(targetApp) && screen != 1) {
                return ActionOutcome.inspection("ok", currentPkg(), currentElements());
            }
            return ActionOutcome.error("TIMEOUT", "wrong pkg", currentPkg());
        }
        @Override public ActionOutcome inspectScreen(String targetApp) {
            return ActionOutcome.inspection("ok", currentPkg(), currentElements());
        }
        @Override public ActionOutcome click(String viewId, String contentDesc, String text, String targetApp) {
            String all = (viewId + " " + contentDesc + " " + text).toLowerCase(Locale.ROOT);
            if (all.contains("duration") || all.contains("5s") || all.contains("8s")) {
                durationTouched = true;
            }
            if ("add_media".equals(viewId)) {
                screen = 1;
                return ActionOutcome.success("picker_opened", JarvisAccessibilityService.PKG_GOOGLE_PHOTOPICKER);
            }
            if ("done".equals(viewId)) {
                screen = 2;
                return ActionOutcome.success("done", JarvisAccessibilityService.PKG_GOOGLE_FLOW);
            }
            if ("generate_btn".equals(viewId)) {
                screen = 4;
                return ActionOutcome.success("generated", JarvisAccessibilityService.PKG_GOOGLE_FLOW);
            }
            if ("download_button".equals(viewId)) {
                screen = 0;
                promptText = "";
                sceneIdx++;
                return ActionOutcome.success("downloaded", JarvisAccessibilityService.PKG_GOOGLE_FLOW);
            }
            return ActionOutcome.error("NO", "not clickable", targetApp);
        }
        @Override public ActionOutcome tapAt(float x, float y, String targetApp) {
            if (screen == 1 && x >= 16 && x <= 356 && y >= 360 && y <= 700) {
                return ActionOutcome.success("selected_tile", JarvisAccessibilityService.PKG_GOOGLE_PHOTOPICKER);
            }
            return ActionOutcome.error("NO", "unhandled tap", targetApp);
        }
        @Override public ActionOutcome setText(String viewId, String contentDesc, String text, String value, String targetApp) {
            promptText = value;
            enteredPrompts.add(value);
            return ActionOutcome.success("typed", currentPkg());
        }
        @Override public ActionOutcome scroll(String direction, String targetApp) { return ActionOutcome.success("ok", currentPkg()); }
        @Override public ActionOutcome goBack(String targetApp) { return ActionOutcome.success("ok", currentPkg()); }
        @Override public ActionOutcome findFlowPickerVisualThumbnail(String p, String s, String f, int sc, String n) {
            return ActionOutcome.error("ELEMENT_NOT_FOUND", "LOW_CONFIDENCE (best=0.350 < 0.740)",
                JarvisAccessibilityService.PKG_GOOGLE_PHOTOPICKER);
        }
        @Override public ActionOutcome verifyFlowAttachmentVisualMatch(String p, String s, String f) {
            return ActionOutcome.success("MATCH (score=0.910, variant=CENTER_SQ_INSET, bounds=41,1600,245,1804)",
                JarvisAccessibilityService.PKG_GOOGLE_FLOW);
        }
    }
}
