package com.jarvis.ai;

import com.jarvis.ai.ArtifactVerifier.ImageProbeResult;
import com.jarvis.ai.ArtifactVerifier.MediaProbe;
import com.jarvis.ai.ArtifactVerifier.VideoProbeResult;
import com.jarvis.ai.AutomationDriver.ActionOutcome;
import com.jarvis.ai.AutomationDriver.UiElementInfo;
import com.jarvis.ai.ImageArtifactImporter.ImageImportCandidate;
import com.jarvis.ai.ImageArtifactImporter.ImportBatchResult;
import com.jarvis.ai.MediaPermissionHelper.MediaPermissionController;
import com.jarvis.ai.MediaPermissionHelper.PermissionStatus;
import com.jarvis.ai.MediaStoreImageScanner.DiscoveredImage;
import com.jarvis.ai.MediaStoreImageScanner.MediaBaseline;
import com.jarvis.ai.MediaStoreImageScanner.MediaScanner;
import com.jarvis.ai.TaskModels.StepOutcome;
import java.io.ByteArrayInputStream;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Queue;
import java.util.Set;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * Unit tests for JARVIS Meta AI Image Auto-Save:
 * Android 12/13/14+ permission rules, MediaStore post-download timestamp/ID filtering,
 * ImageArtifactImporter copy + decode + size + SHA-256 verification + deduplication,
 * and MetaAiStepAutomation strict WAITING_USER vs COMPLETED outcomes.
 */
public class MetaAiAutoSaveTest {

    @Rule
    public TemporaryFolder tempFolder = new TemporaryFolder();

    @Test
    public void mediaPermissionHelperEvaluatesAndroid12And13And14ApisCorrectly() {
        assertArrayEquals(
            new String[]{MediaPermissionHelper.PERM_READ_EXTERNAL_STORAGE},
            MediaPermissionHelper.requiredPermissionsForApi(32)
        );
        assertArrayEquals(
            new String[]{MediaPermissionHelper.PERM_READ_MEDIA_IMAGES},
            MediaPermissionHelper.requiredPermissionsForApi(33)
        );
        assertArrayEquals(
            new String[]{
                MediaPermissionHelper.PERM_READ_MEDIA_IMAGES,
                MediaPermissionHelper.PERM_READ_MEDIA_VISUAL_USER_SELECTED
            },
            MediaPermissionHelper.requiredPermissionsForApi(34)
        );

        assertEquals(
            PermissionStatus.FULL_GRANTED,
            MediaPermissionHelper.evaluatePermissionState(
                32,
                MediaPermissionHelper.PERM_READ_EXTERNAL_STORAGE::equals
            )
        );
        assertEquals(
            PermissionStatus.DENIED,
            MediaPermissionHelper.evaluatePermissionState(32, p -> false)
        );

        assertEquals(
            PermissionStatus.FULL_GRANTED,
            MediaPermissionHelper.evaluatePermissionState(
                33,
                MediaPermissionHelper.PERM_READ_MEDIA_IMAGES::equals
            )
        );
        assertEquals(
            PermissionStatus.DENIED,
            MediaPermissionHelper.evaluatePermissionState(33, p -> false)
        );

        assertEquals(
            PermissionStatus.FULL_GRANTED,
            MediaPermissionHelper.evaluatePermissionState(
                34,
                MediaPermissionHelper.PERM_READ_MEDIA_IMAGES::equals
            )
        );
        assertEquals(
            PermissionStatus.PARTIAL_USER_SELECTED,
            MediaPermissionHelper.evaluatePermissionState(
                34,
                MediaPermissionHelper.PERM_READ_MEDIA_VISUAL_USER_SELECTED::equals
            )
        );
        assertEquals(
            PermissionStatus.DENIED,
            MediaPermissionHelper.evaluatePermissionState(34, p -> false)
        );
    }

    @Test
    public void mediaStoreFilterRejectsPreExistingIdsPendingAndPreBaselineTimestamps() {
        Set<Long> existingIds = new HashSet<>(Arrays.asList(101L, 102L));
        MediaBaseline baseline = new MediaBaseline(1_700_000_010_500L, existingIds);

        List<DiscoveredImage> rows = Arrays.asList(
            // Old image from before baseline second
            new DiscoveredImage(201L, null, "old_before_sec.png", "image/png", 2048L, 1_700_000_009L, 1_700_000_009L, 1_700_000_009_000L, false),
            // New ID in the same second, embedded capture time may be older
            new DiscoveredImage(202L, null, "same_sec_earlier_ms.png", "image/png", 2048L, 1_700_000_010L, 1_700_000_010L, 1_700_000_010_100L, false),
            // Already existed in baseline snapshot IDs
            new DiscoveredImage(101L, null, "already_present.png", "image/png", 2048L, 1_700_000_012L, 1_700_000_012L, 1_700_000_012_000L, false),
            // Still IS_PENDING=1 on Android 10+
            new DiscoveredImage(203L, null, "pending.png", "image/png", 2048L, 1_700_000_012L, 1_700_000_012L, 1_700_000_012_000L, true),
            // Zero-byte broken entry
            new DiscoveredImage(204L, null, "empty.png", "image/png", 0L, 1_700_000_012L, 1_700_000_012L, 1_700_000_012_000L, false),
            // Truly new downloaded image saved strictly after baseline
            new DiscoveredImage(205L, null, "meta_ai_new.png", "image/png", 4096L, 1_700_000_011L, 1_700_000_011L, 1_700_000_011_200L, false)
        );

        List<DiscoveredImage> accepted = MediaStoreImageScanner.filterNewMediaEntries(rows, baseline);
        assertEquals(2, accepted.size());
        assertEquals(202L, accepted.get(0).mediaStoreId);
        assertEquals(205L, accepted.get(1).mediaStoreId);
        assertEquals("meta_ai_new.png", accepted.get(1).displayName);
        List<DiscoveredImage> incomplete = MediaStoreImageScanner.filterNewMediaEntries(
            rows, new MediaBaseline(baseline.timestampMs, existingIds, false));
        assertEquals(1, incomplete.size());
        assertEquals(205L, incomplete.get(0).mediaStoreId);
    }

    @Test
    public void imageArtifactImporterCopiesVerifiesDecodeSizeSha256AndPreventsDuplicates() throws Exception {
        ProjectRepository repo = new ProjectRepository(tempFolder.getRoot());
        repo.saveProject("proj_imp", "Test", "सीन 1: परीक्षण।", "v.mp3", "audio/mpeg", "audio".getBytes(StandardCharsets.UTF_8));

        final byte[] validBytes1 = "fake-png-image-one".getBytes(StandardCharsets.UTF_8);
        final byte[] validBytes2 = "fake-png-image-two".getBytes(StandardCharsets.UTF_8);
        final byte[] corruptBytes = "corrupt-not-an-image".getBytes(StandardCharsets.UTF_8);

        ArtifactVerifier selectiveVerifier = new ArtifactVerifier(new MediaProbe() {
            @Override
            public ImageProbeResult inspectImage(File file) {
                try {
                    byte[] content = java.nio.file.Files.readAllBytes(file.toPath());
                    if (Arrays.equals(content, corruptBytes)) {
                        return new ImageProbeResult(false, 0, 0, "", "Corrupt bitmap header");
                    }
                    return new ImageProbeResult(true, 1024, 1024, "image/png", "ok");
                } catch (Exception e) {
                    return new ImageProbeResult(false, 0, 0, "", e.getMessage());
                }
            }

            @Override
            public VideoProbeResult inspectVideo(File file) {
                return new VideoProbeResult(false, false, false, 0L, 0, 0, "", "");
            }
        });

        ImageArtifactImporter importer = new ImageArtifactImporter(null, repo, selectiveVerifier);

        // Batch 1: 1 corrupt + 1 valid + 1 duplicate of valid
        List<ImageImportCandidate> batch1 = Arrays.asList(
            new ImageImportCandidate(null, "bad.png", ImageArtifactImporter.SOURCE_MEDIASTORE_AUTOSAVE, 10L, 100L,
                () -> new ByteArrayInputStream(corruptBytes)),
            new ImageImportCandidate(null, "scene1.png", ImageArtifactImporter.SOURCE_MEDIASTORE_AUTOSAVE, 11L, 101L,
                () -> new ByteArrayInputStream(validBytes1)),
            new ImageImportCandidate(null, "scene1_copy.png", ImageArtifactImporter.SOURCE_MEDIASTORE_AUTOSAVE, 12L, 102L,
                () -> new ByteArrayInputStream(validBytes1))
        );

        ImportBatchResult res1 = importer.importAndVerifyImages("proj_imp", batch1);
        assertTrue(res1.updated);
        assertEquals(1, res1.importedCount);
        assertEquals(1, res1.skippedDuplicateCount);
        assertEquals(1, res1.failedCount);
        assertEquals(1, res1.totalVerifiedCount);

        File imagesDir = new File(tempFolder.getRoot(), "proj_imp/artifacts/images");
        File[] filesAfterBatch1 = imagesDir.listFiles();
        assertEquals(1, filesAfterBatch1 != null ? filesAfterBatch1.length : 0);

        // Batch 2: duplicate mediaStoreId=11 skipped + new validBytes2 appended safely without losing scene1
        List<ImageImportCandidate> batch2 = Arrays.asList(
            new ImageImportCandidate(null, "scene1_again.png", ImageArtifactImporter.SOURCE_MEDIASTORE_AUTOSAVE, 11L, 101L,
                () -> new ByteArrayInputStream(validBytes1)),
            new ImageImportCandidate(null, "scene2.png", ImageArtifactImporter.SOURCE_MEDIASTORE_AUTOSAVE, 13L, 103L,
                () -> new ByteArrayInputStream(validBytes2))
        );

        ImportBatchResult res2 = importer.importAndVerifyImages("proj_imp", batch2);
        assertTrue(res2.updated);
        assertEquals(1, res2.importedCount);
        assertEquals(1, res2.skippedDuplicateCount);
        assertEquals(2, res2.totalVerifiedCount);

        JSONObject artifacts = repo.loadWorkflowArtifacts("proj_imp");
        JSONArray generated = artifacts.optJSONArray("generatedImages");
        assertEquals(2, generated.length());
        assertEquals(ProjectRepository.computeSha256Hex(validBytes1), generated.getJSONObject(0).getString("sha256"));
        assertEquals(ProjectRepository.computeSha256Hex(validBytes2), generated.getJSONObject(1).getString("sha256"));
        assertEquals(1024, generated.getJSONObject(0).getInt("width"));
        assertEquals(validBytes1.length, generated.getJSONObject(0).getLong("sizeBytes"));
    }

    @Test
    public void metaAiAutoSaveEnforcesPermissionsDownloadUiAndBaselineTimestampBeforeCompleting() throws Exception {
        ProjectRepository repo = new ProjectRepository(tempFolder.getRoot());
        repo.saveProject("proj_auto", "Test", "सीन 1: ऑटो सेव।", "v.mp3", "audio/mpeg", "audio".getBytes(StandardCharsets.UTF_8));
        repo.updateWorkflowArtifacts("proj_auto", art -> {
            art.put("chatgptImagePrompts", new JSONArray().put("Golden lotus pond sunrise 16:9"));
            art.put("chatgptImagePromptsVerified", true);
        });

        ArtifactVerifier verifier = new ArtifactVerifier(new MediaProbe() {
            @Override
            public ImageProbeResult inspectImage(File file) {
                return new ImageProbeResult(true, 1024, 1024, "image/png", "ok");
            }

            @Override
            public VideoProbeResult inspectVideo(File file) {
                return new VideoProbeResult(false, false, false, 0L, 0, 0, "", "");
            }
        });
        ImageArtifactImporter importer = new ImageArtifactImporter(null, repo, verifier);

        // 1. Permission DENIED -> requests permission & returns WAITING_USER without touching Meta AI
        final int[] permRequests = {0};
        final PermissionStatus[] currentPerm = {PermissionStatus.DENIED};
        MediaPermissionController permCtrl = new MediaPermissionController() {
            @Override
            public PermissionStatus checkStatus() {
                return currentPerm[0];
            }

            @Override
            public boolean requestPermission() {
                permRequests[0]++;
                return true;
            }
        };

        StubDriver noPermDriver = new StubDriver();
        MetaAiStepAutomation permBlocked = new MetaAiStepAutomation(
            repo, noPermDriver, verifier, permCtrl, emptyScanner(), importer, 30L, 20L, 20L, 0L
        );
        StepOutcome permOutcome = permBlocked.execute("proj_auto");
        assertEquals(StepOutcome.Type.WAITING_USER, permOutcome.type);
        assertEquals("MEDIA_PERMISSION_REQUIRED", permOutcome.waitingReason);
        assertEquals(1, permRequests[0]);
        assertTrue(noPermDriver.launchedApps.isEmpty() && noPermDriver.launchedUrls.isEmpty());

        // 2. Permission granted, Meta AI opens & submits prompt, but NO Download/Save UI -> DOWNLOAD_UI_NOT_FOUND
        currentPerm[0] = PermissionStatus.FULL_GRANTED;
        StubDriver noDlUiDriver = new StubDriver();
        noDlUiDriver.verifiedMetaPkg = "com.facebook.stella";
        List<UiElementInfo> inputScreen = Arrays.asList(
            new UiElementInfo("input", "EditText", "Ask Meta AI", "", "Ask Meta AI", true, true, false, true),
            new UiElementInfo("send", "ImageButton", "Send", "", "", true, false, false, true)
        );
        noDlUiDriver.fgResult = ActionOutcome.inspection("ok", "com.facebook.stella", inputScreen);
        noDlUiDriver.inspectQueue.add(ActionOutcome.inspection("ok", "com.facebook.stella", inputScreen));
        noDlUiDriver.inspectQueue.add(ActionOutcome.inspection("ok", "com.facebook.stella", Collections.singletonList(
            new UiElementInfo("img_only", "ImageView", "Generated result", "", "", false, false, false, true)
        )));

        MetaAiStepAutomation noDlAuto = new MetaAiStepAutomation(
            repo, noDlUiDriver, verifier, permCtrl, emptyScanner(), importer, 30L, 10L, 10L, 0L
        );
        StepOutcome noDlOutcome = noDlAuto.execute("proj_auto");
        assertEquals(StepOutcome.Type.WAITING_USER, noDlOutcome.type);
        assertEquals("DOWNLOAD_UI_NOT_FOUND", noDlOutcome.waitingReason);

        // 3. Download button clicked, but MediaStore scanner only returns stale pre-baseline image -> rejected -> WAITING_USER
        StubDriver staleMediaDriver = new StubDriver();
        staleMediaDriver.verifiedMetaPkg = "com.facebook.stella";
        staleMediaDriver.fgResult = ActionOutcome.inspection("ok", "com.facebook.stella", inputScreen);
        staleMediaDriver.inspectQueue.add(ActionOutcome.inspection("ok", "com.facebook.stella", inputScreen));
        staleMediaDriver.inspectQueue.add(ActionOutcome.inspection("ok", "com.facebook.stella", Collections.singletonList(
            new UiElementInfo("dl_btn", "ImageButton", "Download image", "Download", "", true, false, false, true)
        )));
        byte[] oldBytes = "old-image-bytes".getBytes(StandardCharsets.UTF_8);
        MediaScanner staleScanner = new MediaScanner() {
            @Override
            public MediaBaseline captureBaseline() {
                return new MediaBaseline(2_000_000_000_500L, Collections.singleton(55L));
            }

            @Override
            public List<DiscoveredImage> findNewImagesSince(MediaBaseline baseline, long timeoutMs) {
                return Arrays.asList(
                    new DiscoveredImage(55L, null, "pre_existing.png", "image/png", oldBytes.length, 2_000_000_005L, 2_000_000_005L, 0L, false,
                        () -> new ByteArrayInputStream(oldBytes)),
                    new DiscoveredImage(56L, null, "stale_ts.png", "image/png", oldBytes.length, 1_999_999_999L, 1_999_999_999L, 0L, false,
                        () -> new ByteArrayInputStream(oldBytes))
                );
            }
        };
        MetaAiStepAutomation staleAuto = new MetaAiStepAutomation(
            repo, staleMediaDriver, verifier, permCtrl, staleScanner, importer, 30L, 20L, 20L, 0L
        );
        StepOutcome staleOutcome = staleAuto.execute("proj_auto");
        assertEquals(StepOutcome.Type.WAITING_USER, staleOutcome.type);
        assertEquals("MEDIASTORE_NEW_IMAGE_NOT_FOUND", staleOutcome.waitingReason);
        assertEquals(0, repo.loadWorkflowArtifacts("proj_auto").optJSONArray("generatedImages") != null
            ? repo.loadWorkflowArtifacts("proj_auto").optJSONArray("generatedImages").length()
            : 0);

        // 4. Resume the previous download after delayed indexing, without relaunch or duplicate click.
        StubDriver okDriver = new StubDriver();
        okDriver.verifiedMetaPkg = "com.facebook.stella";
        okDriver.fgResult = ActionOutcome.inspection("ok", "com.facebook.stella", inputScreen);
        okDriver.inspectQueue.add(ActionOutcome.inspection("ok", "com.facebook.stella", inputScreen));
        okDriver.inspectQueue.add(ActionOutcome.inspection("ok", "com.facebook.stella", Collections.singletonList(
            new UiElementInfo("dl_btn", "ImageButton", "Save image", "Save image", "", true, false, false, true)
        )));

        byte[] freshBytes = "fresh-meta-ai-png-data".getBytes(StandardCharsets.UTF_8);
        MediaScanner freshScanner = new MediaScanner() {
            @Override
            public MediaBaseline captureBaseline() {
                throw new AssertionError("Resume must reuse the pre-download baseline");
            }

            @Override
            public List<DiscoveredImage> findNewImagesSince(MediaBaseline baseline, long timeoutMs) {
                assertEquals(2_000_000_000_500L, baseline.timestampMs);
                assertTrue(baseline.existingMediaIds.contains(55L));
                return Collections.singletonList(
                    new DiscoveredImage(
                        900L,
                        null,
                        "meta_ai_lotus.png",
                        "image/png",
                        freshBytes.length,
                        2_000_000_012L,
                        2_000_000_012L,
                        2_000_000_012_100L,
                        false,
                        () -> new ByteArrayInputStream(freshBytes)
                    )
                );
            }
        };

        MetaAiStepAutomation okAuto = new MetaAiStepAutomation(
            repo, okDriver, verifier, permCtrl, freshScanner, importer, 30L, 20L, 20L, 0L
        );
        StepOutcome completed = okAuto.execute("proj_auto");
        assertEquals(StepOutcome.Type.COMPLETED, completed.type);
        assertTrue(completed.detail.contains("All 1 Meta AI prompts completed"));
        assertTrue(completed.detail.contains("images saved and SHA-256 verified"));
        assertTrue(okDriver.launchedApps.isEmpty());
        assertFalse(repo.loadWorkflowArtifacts("proj_auto").has("metaAiPendingDownload"));

        JSONObject savedArt = repo.loadWorkflowArtifacts("proj_auto");
        JSONArray savedImages = savedArt.optJSONArray("generatedImages");
        assertEquals(1, savedImages.length());
        assertEquals(ProjectRepository.computeSha256Hex(freshBytes), savedImages.getJSONObject(0).getString("sha256"));
        assertTrue(savedImages.getJSONObject(0).getString("relativePath").startsWith("artifacts/images/"));
        assertEquals("mediastore_autosave", savedImages.getJSONObject(0).getString("source"));
        assertTrue(repo.resolveArtifactFile("proj_auto", savedImages.getJSONObject(0).getString("relativePath")).exists());
    }

    private static MediaScanner emptyScanner() {
        return new MediaScanner() {
            @Override
            public MediaBaseline captureBaseline() {
                return new MediaBaseline(System.currentTimeMillis(), Collections.emptySet());
            }

            @Override
            public List<DiscoveredImage> findNewImagesSince(MediaBaseline baseline, long timeoutMs) {
                return Collections.emptyList();
            }
        };
    }

    private static final class StubDriver implements AutomationDriver {
        String verifiedMetaPkg = "";
        final List<String> launchedApps = new ArrayList<>();
        final List<String> launchedUrls = new ArrayList<>();
        ActionOutcome fgResult = ActionOutcome.error("TIMEOUT", "timeout", "");
        final Queue<ActionOutcome> inspectQueue = new ArrayDeque<>();

        @Override
        public boolean isAccessibilityRegistered() {
            return true;
        }

        @Override
        public boolean isAccessibilityConnected() {
            return true;
        }

        @Override
        public boolean launchApp(String targetAlias) {
            launchedApps.add(targetAlias);
            return true;
        }

        @Override
        public boolean launchUrl(String url, String targetAlias) {
            launchedUrls.add(url);
            return true;
        }

        @Override
        public ActionOutcome waitForForeground(String targetAlias, long timeoutMs) {
            return fgResult;
        }

        @Override
        public ActionOutcome inspectScreen(String targetAlias) {
            return inspectQueue.isEmpty() ? fgResult : inspectQueue.poll();
        }

        @Override
        public ActionOutcome setText(String viewId, String contentDesc, String text, String inputText, String targetAlias) {
            return ActionOutcome.success("ok", targetAlias);
        }

        @Override
        public ActionOutcome click(String viewId, String contentDesc, String text, String targetAlias) {
            return ActionOutcome.success("ok", targetAlias);
        }

        @Override
        public ActionOutcome scroll(String direction, String targetAlias) {
            return ActionOutcome.success("ok", targetAlias);
        }

        @Override
        public ActionOutcome swipe(String direction, String targetAlias) {
            return ActionOutcome.success("swiped " + direction, targetAlias);
        }

        @Override
        public ActionOutcome goBack(String targetAlias) {
            return ActionOutcome.success("back", targetAlias);
        }

        @Override
        public ActionOutcome tapAt(float x, float y, String targetAlias) {
            return ActionOutcome.success("tap", targetAlias);
        }

        @Override
        public ActionOutcome captureVisibleResponse(String targetAlias) {
            return ActionOutcome.capture("ok", targetAlias, "");
        }

        @Override
        public String getVerifiedPackage(String targetAlias) {
            return "meta_ai".equals(targetAlias) ? verifiedMetaPkg : "";
        }
    }
}
