package com.jarvis.ai;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.jarvis.ai.ArtifactVerifier.ArtifactCheckResult;
import com.jarvis.ai.ArtifactVerifier.ImageProbeResult;
import com.jarvis.ai.ArtifactVerifier.MediaProbe;
import com.jarvis.ai.ArtifactVerifier.VideoProbeResult;
import com.jarvis.ai.AutomationDriver.ActionOutcome;
import com.jarvis.ai.AutomationDriver.UiElementInfo;
import com.jarvis.ai.MediaPermissionHelper.MediaPermissionController;
import com.jarvis.ai.MediaPermissionHelper.PermissionStatus;
import com.jarvis.ai.MediaStoreImageScanner.DiscoveredImage;
import com.jarvis.ai.MediaStoreImageScanner.MediaBaseline;
import com.jarvis.ai.MediaStoreImageScanner.MediaScanner;
import com.jarvis.ai.TaskModels.StepOutcome;
import java.io.ByteArrayInputStream;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

/**
 * JARVIS V1543 regression suite verifying the confirmed real-device Meta AI UI:
 * Image edit (title) -> top-left X (Close) -> top-right overflow menu (⋮)
 * -> overflow popup (Save, Copy, Share) -> Save (first option) -> MediaStore verification
 * -> Close (X) -> conversation return verification -> automatic next scene progression
 * -> Sample 4 internal animation handoff (no Google Flow).
 */
public class MetaAiV1543ImageEditOverflowSaveTest {

    private static final String PREFIX =
        "Create a professional text-free editorial infographic illustration in 16:9 landscape, 4K resolution, pure flat white background.";
    private static final String CHAT_HEADER = "Meta AI Infographic Studio";

    @Rule
    public TemporaryFolder tempFolder = new TemporaryFolder();

    @Test
    public void fullMultiSceneImageEditOverflowSaveCloseAndNextSceneProgression() throws Exception {
        String projectId = "v1543_full_multi_scene";
        List<String> prompts = Arrays.asList(
            PREFIX + " Scene one sunrise valley",
            PREFIX + " Scene two ancient stone bridge",
            PREFIX + " Scene three glowing observatory"
        );
        File root = tempFolder.newFolder("v1543_repo_1");
        ProjectRepository repo = new ProjectRepository(root);
        seedProject(repo, projectId, prompts, 0);

        final int[] screenState = new int[] { 0 }; // 0=chat, 1=image_edit, 2=overflow_open
        final int[] activeScene = new int[] { 0 };
        final Set<Long> knownIds = new HashSet<>();
        final long[] nextMediaId = new long[] { 1001L };
        final List<String> mediaPayloads = Arrays.asList(
            "v1543-real-scene-1-bytes",
            "v1543-real-scene-2-bytes",
            "v1543-real-scene-3-bytes"
        );
        final List<String> clickLog = new ArrayList<>();
        final List<String> sentPrompts = new ArrayList<>();
        final List<float[]> tapLog = new ArrayList<>();

        final List<UiElementInfo> imageEditScreen = Arrays.asList(
            closeXButton(),
            imageEditTitle(),
            overflowDotsButton("com.facebook.stella:id/overflow_btn", "More options", "\u22ee", true),
            new UiElementInfo("edit_img", "android.widget.ImageView", "Generated image", "", "",
                false, false, false, true, 40, 260, 1040, 1460)
        );
        final List<UiElementInfo> overflowPopup = Arrays.asList(
            closeXButton(),
            imageEditTitle(),
            new UiElementInfo("", "android.widget.TextView", "", "Save", "",
                false, false, false, true, 640, 210, 1020, 320),
            new UiElementInfo("", "android.widget.TextView", "", "Copy", "",
                false, false, false, true, 640, 324, 1020, 434),
            new UiElementInfo("", "android.widget.TextView", "", "Share", "",
                false, false, false, true, 640, 438, 1020, 548)
        );

        final boolean[] generatedCurrent = new boolean[] { false };
        final boolean[] saveTriggered = new boolean[] { false };
        final String[] currentDraft = new String[] { "" };
        final AtomicInteger latestCreatedId = new AtomicInteger(-1);

        StubDriver driver = new StubDriver("com.facebook.stella") {
            @Override
            public ActionOutcome setText(String viewId, String contentDesc, String text, String value, String targetAlias) {
                sentPrompts.add(value);
                currentDraft[0] = value;
                generatedCurrent[0] = false;
                return ActionOutcome.success("pasted", pkg);
            }

            @Override
            public ActionOutcome click(String viewId, String contentDesc, String text, String targetAlias) {
                String label = !text.isEmpty() ? text : (!contentDesc.isEmpty() ? contentDesc : viewId);
                clickLog.add(label);
                if ("Send".equalsIgnoreCase(label)) {
                    currentDraft[0] = "";
                    generatedCurrent[0] = true;
                    return ActionOutcome.success("sent", pkg);
                }
                if ("More options".equalsIgnoreCase(contentDesc) || "\u22ee".equals(text) || "More options".equalsIgnoreCase(label)) {
                    screenState[0] = 2;
                    return ActionOutcome.success("overflow_opened", pkg);
                }
                if ("Save".equalsIgnoreCase(label)) {
                    saveTriggered[0] = true;
                    screenState[0] = 1; // popup dismisses back to Image edit
                    return ActionOutcome.success("saved", pkg);
                }
                if ("Close".equalsIgnoreCase(label)) {
                    screenState[0] = 0;
                    generatedCurrent[0] = false;
                    activeScene[0] = activeScene[0] + 1;
                    return ActionOutcome.success("closed", pkg);
                }
                return ActionOutcome.error("UNKNOWN_CLICK", label, pkg);
            }

            @Override
            public ActionOutcome tapAt(float x, float y, String targetAlias) {
                tapLog.add(new float[] { x, y });
                if (screenState[0] == 0 && generatedCurrent[0] && y >= 620f && y <= 1420f) {
                    screenState[0] = 1;
                    return ActionOutcome.success("opened_image_edit", pkg);
                }
                if (screenState[0] == 2 && x >= 640f && x <= 1020f && y >= 210f && y <= 320f) {
                    saveTriggered[0] = true;
                    screenState[0] = 1;
                    return ActionOutcome.success("save_gesture", pkg);
                }
                return ActionOutcome.error("NO_TAP_TARGET", x + "," + y, pkg);
            }

            @Override
            public ActionOutcome inspectScreen(String targetAlias) {
                if (screenState[0] == 1) {
                    return ActionOutcome.inspection("image_edit", pkg, imageEditScreen);
                }
                if (screenState[0] == 2) {
                    return ActionOutcome.inspection("overflow_open", pkg, overflowPopup);
                }
                List<UiElementInfo> nodes = new ArrayList<>();
                nodes.add(headerNode(CHAT_HEADER));
                nodes.add(historyList());
                if (generatedCurrent[0]) {
                    String currentPrompt = prompts.get(activeScene[0]);
                    nodes.add(promptView(currentPrompt.substring(0, 60) + "...", currentPrompt, 140, 220, 560));
                    nodes.add(mediaItem("com.facebook.stella:id/conversation_media_item_" + activeScene[0] + "_0",
                        60, 620, 1020, 1420));
                    nodes.add(imageLabel("Image 1", 60, 620, 1020, 1420));
                }
                nodes.add(currentDraft[0].isEmpty()
                    ? replyComposer()
                    : new UiElementInfo("", "android.widget.EditText", "Reply\u2026", currentDraft[0], "Reply\u2026",
                        true, true, false, true, 40, 2110, 920, 2240, false,
                        null, false, false, "", MetaAiMessageReadback.capture(currentDraft[0], null), true));
                if (!currentDraft[0].isEmpty() && !generatedCurrent[0]) {
                    nodes.add(new UiElementInfo("com.facebook.stella:id/send", "android.widget.ImageButton",
                        "Send", "", "", true, false, false, true, 932, 2120, 1040, 2230));
                }
                return ActionOutcome.inspection("chat", pkg, nodes);
            }
        };

        MediaScanner scanner = new MediaScanner() {
            @Override
            public MediaBaseline captureBaseline() {
                return new MediaBaseline(2_400_000_000_000L, new HashSet<>(knownIds));
            }

            @Override
            public List<DiscoveredImage> findNewImagesSince(MediaBaseline baseline, long timeoutMs) {
                if (!saveTriggered[0]) return Collections.emptyList();
                saveTriggered[0] = false;
                long id = nextMediaId[0]++;
                knownIds.add(id);
                latestCreatedId.set((int) id);
                byte[] bytes = mediaPayloads.get(Math.min(activeScene[0], mediaPayloads.size() - 1))
                    .getBytes(StandardCharsets.UTF_8);
                long sec = baseline.timestampSeconds + 2L;
                return Collections.singletonList(new DiscoveredImage(
                    id, null, "meta_edit_" + id + ".png", "image/png", bytes.length,
                    sec, sec, sec * 1000L, false, () -> new ByteArrayInputStream(bytes)
                ));
            }
        };

        ArtifactVerifier verifier = validImageVerifier();
        MetaAiStepAutomation auto = new MetaAiStepAutomation(
            repo, driver, verifier, grantedController(), scanner,
            new ImageArtifactImporter(null, repo, verifier), 40L, 4000L, 40L, 0L
        );

        Map<String, String> seenEvents = new HashMap<>();
        List<String> finalActions = new ArrayList<>();
        MetaAiStepAutomation.DiagnosticsListener listener = d -> {
            if (d == null) return;
            if (d.diagnosticEventLog != null) {
                for (String ev : d.diagnosticEventLog.split(" -> ")) {
                    seenEvents.put(ev.trim(), d.nextAction);
                }
            }
            if (d.nextAction != null && !d.nextAction.isEmpty()) {
                finalActions.add(d.nextAction);
            }
        };

        // Scene 1 -> CONTINUE
        StepOutcome s1 = auto.execute(projectId, 0, listener);
        assertEquals("Scene 1 should CONTINUE: " + s1.waitingReason + " " + s1.detail, StepOutcome.Type.CONTINUE, s1.type);
        assertEquals(1, repo.loadWorkflowArtifacts(projectId).getInt("metaAiNextPromptIndex"));
        assertEquals(1, repo.loadWorkflowArtifacts(projectId).getJSONArray("generatedImages").length());

        // Scene 2 -> CONTINUE
        StepOutcome s2 = auto.execute(projectId, 0, listener);
        assertEquals("Scene 2 should CONTINUE: " + s2.waitingReason + " " + s2.detail, StepOutcome.Type.CONTINUE, s2.type);
        assertEquals(2, repo.loadWorkflowArtifacts(projectId).getInt("metaAiNextPromptIndex"));
        assertEquals(2, repo.loadWorkflowArtifacts(projectId).getJSONArray("generatedImages").length());

        // Scene 3 -> COMPLETED (hands off directly to internal Sample 4 animation, NO Google Flow!)
        StepOutcome s3 = auto.execute(projectId, 0, listener);
        assertEquals("Scene 3 should COMPLETED: " + s3.waitingReason + " " + s3.detail, StepOutcome.Type.COMPLETED, s3.type);
        assertEquals(3, repo.loadWorkflowArtifacts(projectId).getJSONArray("generatedImages").length());
        assertEquals(prompts, sentPrompts);
        assertFalse("Must never click Copy", clickLog.contains("Copy"));
        assertFalse("Must never click Share", clickLog.contains("Share"));
        assertTrue("Must close Image edit via X between scenes", clickLog.contains("Close"));
        assertTrue("Missing IMAGE_EDIT_SCREEN_VERIFIED", seenEvents.containsKey(MetaAiStepAutomation.EVENT_IMAGE_EDIT_SCREEN_VERIFIED));
        assertTrue("Missing OVERFLOW_MENU_CLICK_ATTEMPTED", seenEvents.containsKey(MetaAiStepAutomation.EVENT_OVERFLOW_MENU_CLICK_ATTEMPTED));
        assertTrue("Missing OVERFLOW_MENU_OPENED", seenEvents.containsKey(MetaAiStepAutomation.EVENT_OVERFLOW_MENU_OPENED));
        assertTrue("Missing SAVE_OPTION_LOCATED", seenEvents.containsKey(MetaAiStepAutomation.EVENT_SAVE_OPTION_LOCATED));
        assertTrue("Missing IMAGE_EDIT_CLOSE_CLICKED", seenEvents.containsKey(MetaAiStepAutomation.EVENT_IMAGE_EDIT_CLOSE_CLICKED));
        assertTrue("Missing CONVERSATION_RETURN_VERIFIED", seenEvents.containsKey(MetaAiStepAutomation.EVENT_CONVERSATION_RETURN_VERIFIED));
        assertTrue("Completed nextAction should reference internal Sample 4 animation",
            finalActions.stream().anyMatch(a -> a.contains("Sample 4")));
        assertFalse("Diagnostic nextAction must NOT reference Google Flow",
            finalActions.stream().anyMatch(a -> a.toLowerCase().contains("google flow")));
    }

    @Test
    public void actionClickFailureOnOverflowSaveAndCloseUsesVerifiedNodeBoundsGestureFallback() throws Exception {
        String projectId = "v1543_gesture_fallback";
        List<String> prompts = Arrays.asList(
            PREFIX + " Scene one calm ocean",
            PREFIX + " Scene two desert dunes"
        );
        File root = tempFolder.newFolder("v1543_repo_2");
        ProjectRepository repo = new ProjectRepository(root);
        seedProject(repo, projectId, prompts, 0);

        // Verified exact bounds:
        // overflow button: (948, 108, 1044, 204) -> center (996, 156)
        // Save menu row:   (660, 212, 1020, 312) -> center (840, 262)
        // Close (X) btn:   (24, 108, 120, 204)   -> center (72, 156)
        UiElementInfo overflowBtn = overflowDotsButton("", "", "", true); // unlabeled geometry-only ⋮
        UiElementInfo closeBtn = closeXButton();
        final List<UiElementInfo> imageEditScreen = Arrays.asList(
            closeBtn, imageEditTitle(), overflowBtn,
            new UiElementInfo("img", "android.widget.ImageView", "Generated image", "", "",
                false, false, false, true, 40, 260, 1040, 1460)
        );
        final List<UiElementInfo> overflowPopup = Arrays.asList(
            closeBtn, imageEditTitle(),
            new UiElementInfo("", "android.widget.TextView", "", "Save", "",
                false, false, false, true, 660, 212, 1020, 312),
            new UiElementInfo("", "android.widget.TextView", "", "Copy", "",
                false, false, false, true, 660, 316, 1020, 416),
            new UiElementInfo("", "android.widget.TextView", "", "Share", "",
                false, false, false, true, 660, 420, 1020, 520)
        );

        final int[] state = new int[] { 1 }; // Start directly on confirmed chat with generated image -> Image edit -> popup
        final boolean[] inImageEdit = new boolean[] { false };
        final boolean[] overflowOpen = new boolean[] { false };
        final boolean[] saved = new boolean[] { false };
        final List<float[]> gestureTaps = new ArrayList<>();

        repo.updateWorkflowArtifacts(projectId, art -> {
            art.put("metaAiPendingPromptIndex", 0);
            art.put("metaAiPendingPromptText", prompts.get(0));
        });

        StubDriver driver = new StubDriver("com.facebook.stella") {
            @Override
            public ActionOutcome click(String viewId, String contentDesc, String text, String targetAlias) {
                // Force ACTION_CLICK failure on Save and Close to verify node-bounds gesture fallback!
                return ActionOutcome.error("ACTION_CLICK_FAILED", "Accessibility click rejected", pkg);
            }

            @Override
            public ActionOutcome tapAt(float x, float y, String targetAlias) {
                gestureTaps.add(new float[] { x, y });
                if (!inImageEdit[0] && y >= 620f && y <= 1420f) {
                    inImageEdit[0] = true;
                    return ActionOutcome.success("open_viewer", pkg);
                }
                if (inImageEdit[0] && !overflowOpen[0] && x >= 948f && x <= 1044f && y >= 108f && y <= 204f) {
                    overflowOpen[0] = true;
                    return ActionOutcome.success("overflow_gesture", pkg);
                }
                if (overflowOpen[0] && x >= 660f && x <= 1020f && y >= 212f && y <= 312f) {
                    saved[0] = true;
                    overflowOpen[0] = false;
                    return ActionOutcome.success("save_gesture", pkg);
                }
                if (inImageEdit[0] && !overflowOpen[0] && x >= 24f && x <= 120f && y >= 108f && y <= 204f) {
                    inImageEdit[0] = false;
                    state[0] = 0;
                    return ActionOutcome.success("close_gesture", pkg);
                }
                return ActionOutcome.error("UNEXPECTED_TAP", x + "," + y, pkg);
            }

            @Override
            public ActionOutcome inspectScreen(String targetAlias) {
                if (overflowOpen[0]) return ActionOutcome.inspection("popup", pkg, overflowPopup);
                if (inImageEdit[0]) return ActionOutcome.inspection("image_edit", pkg, imageEditScreen);
                List<UiElementInfo> nodes = new ArrayList<>();
                nodes.add(headerNode(CHAT_HEADER));
                nodes.add(historyList());
                if (state[0] == 1) {
                    nodes.add(promptView(prompts.get(0).substring(0, 60) + "...", prompts.get(0), 140, 220, 560));
                    nodes.add(mediaItem("com.facebook.stella:id/conversation_media_item_0_0", 60, 620, 1020, 1420));
                    nodes.add(imageLabel("Image 1", 60, 620, 1020, 1420));
                }
                nodes.add(replyComposer());
                return ActionOutcome.inspection("chat", pkg, nodes);
            }
        };

        MediaScanner scanner = new MediaScanner() {
            @Override public MediaBaseline captureBaseline() {
                return new MediaBaseline(2_400_000_000_000L, Collections.emptySet());
            }
            @Override public List<DiscoveredImage> findNewImagesSince(MediaBaseline baseline, long timeoutMs) {
                if (!saved[0]) return Collections.emptyList();
                byte[] bytes = "v1543-gesture-fallback-image".getBytes(StandardCharsets.UTF_8);
                long sec = baseline.timestampSeconds + 3L;
                return Collections.singletonList(new DiscoveredImage(
                    1101L, null, "gesture_saved.png", "image/png", bytes.length,
                    sec, sec, sec * 1000L, false, () -> new ByteArrayInputStream(bytes)
                ));
            }
        };

        final List<String> events = new ArrayList<>();
        ArtifactVerifier verifier = validImageVerifier();
        MetaAiStepAutomation auto = new MetaAiStepAutomation(
            repo, driver, verifier, grantedController(), scanner,
            new ImageArtifactImporter(null, repo, verifier), 40L, 4000L, 40L, 0L
        );
        StepOutcome outcome = auto.execute(projectId, 0, d -> {
            if (d != null && d.diagnosticEventLog != null) events.add(d.diagnosticEventLog);
        });
        assertEquals("Expected CONTINUE: " + outcome.waitingReason + " " + outcome.detail,
            StepOutcome.Type.CONTINUE, outcome.type);
        assertEquals(1, repo.loadWorkflowArtifacts(projectId).getInt("metaAiNextPromptIndex"));
        assertTrue("Must record SAVE_CLICK_GESTURE_FALLBACK",
            events.stream().anyMatch(e -> e.contains(MetaAiStepAutomation.EVENT_SAVE_CLICK_GESTURE_FALLBACK)));
        // Confirm actual node centers were tapped (never hardcoded coordinates).
        assertTrue("Must tap overflow center (996, 156)",
            gestureTaps.stream().anyMatch(p -> Math.abs(p[0] - 996f) <= 2f && Math.abs(p[1] - 156f) <= 2f));
        assertTrue("Must tap Save center (840, 262)",
            gestureTaps.stream().anyMatch(p -> Math.abs(p[0] - 840f) <= 2f && Math.abs(p[1] - 262f) <= 2f));
        assertTrue("Must tap Close (X) center (72, 156)",
            gestureTaps.stream().anyMatch(p -> Math.abs(p[0] - 72f) <= 2f && Math.abs(p[1] - 156f) <= 2f));
    }

    @Test
    public void missingOverflowMenuAndNoSavedFileNeverMarkSceneVerified() throws Exception {
        String projectId = "v1543_missing_overflow";
        List<String> prompts = Collections.singletonList(PREFIX + " Scene one solitary lighthouse");
        File root = tempFolder.newFolder("v1543_repo_3");
        ProjectRepository repo = new ProjectRepository(root);
        seedProject(repo, projectId, prompts, 0);
        repo.updateWorkflowArtifacts(projectId, art -> {
            art.put("metaAiPendingPromptIndex", 0);
            art.put("metaAiPendingPromptText", prompts.get(0));
        });

        // Image edit screen with Close X and title, NO overflow menu button and NO Download button.
        final List<UiElementInfo> brokenViewer = Arrays.asList(
            closeXButton(), imageEditTitle(),
            new UiElementInfo("img", "android.widget.ImageView", "Generated image", "", "",
                false, false, false, true, 40, 260, 1040, 1460)
        );
        final boolean[] inViewer = new boolean[] { false };
        StubDriver driver = new StubDriver("com.facebook.stella") {
            @Override public ActionOutcome tapAt(float x, float y, String targetAlias) {
                inViewer[0] = true;
                return ActionOutcome.success("opened", pkg);
            }
            @Override public ActionOutcome inspectScreen(String targetAlias) {
                if (inViewer[0]) return ActionOutcome.inspection("broken_viewer", pkg, brokenViewer);
                return ActionOutcome.inspection("chat", pkg, Arrays.asList(
                    headerNode(CHAT_HEADER), historyList(),
                    promptView(prompts.get(0).substring(0, 60) + "...", prompts.get(0), 140, 220, 560),
                    mediaItem("com.facebook.stella:id/conversation_media_item_0_0", 60, 620, 1020, 1420),
                    replyComposer()
                ));
            }
        };

        MediaScanner emptyScanner = new MediaScanner() {
            @Override public MediaBaseline captureBaseline() {
                return new MediaBaseline(2_400_000_000_000L, Collections.emptySet());
            }
            @Override public List<DiscoveredImage> findNewImagesSince(MediaBaseline baseline, long timeoutMs) {
                return Collections.emptyList();
            }
        };

        ArtifactVerifier verifier = validImageVerifier();
        MetaAiStepAutomation auto = new MetaAiStepAutomation(
            repo, driver, verifier, grantedController(), emptyScanner,
            new ImageArtifactImporter(null, repo, verifier), 40L, 200L, 40L, 0L
        );
        StepOutcome outcome = auto.execute(projectId, 0, d -> {});
        assertEquals(StepOutcome.Type.WAITING_USER, outcome.type);
        assertEquals("DOWNLOAD_UI_NOT_FOUND", outcome.waitingReason);
        assertEquals(0, repo.loadWorkflowArtifacts(projectId).optJSONArray("generatedImages") == null
            ? 0 : repo.loadWorkflowArtifacts(projectId).optJSONArray("generatedImages").length());
        assertEquals(0, repo.loadWorkflowArtifacts(projectId).optInt("metaAiNextPromptIndex", 0));
    }

    @Test
    public void duplicateOldImageRejectedAndDelayedPendingDownloadCheckpointRecoversSafely() throws Exception {
        String projectId = "v1543_duplicate_and_delayed";
        List<String> prompts = Arrays.asList(
            PREFIX + " Scene one harbor morning",
            PREFIX + " Scene two night market lanterns"
        );
        File root = tempFolder.newFolder("v1543_repo_4");
        ProjectRepository repo = new ProjectRepository(root);
        seedProject(repo, projectId, prompts, 1);

        final long baseMs = 2_400_000_000_000L;
        final byte[] scene1Bytes = ("verified-scene-1-" + projectId).getBytes(StandardCharsets.UTF_8);
        final byte[] scene2Bytes = "v1543-fresh-scene-2-bytes".getBytes(StandardCharsets.UTF_8);
        repo.updateWorkflowArtifacts(projectId, art -> {
            art.put("metaAiPendingPromptIndex", 1);
            art.put("metaAiPendingPromptText", prompts.get(1));
            art.put("metaAiPendingDownload", new JSONObject()
                .put("sceneIndex", 1)
                .put("sceneNumber", 2)
                .put("timestampMs", baseMs)
                .put("snapshotComplete", true)
                .put("existingIds", new JSONArray().put(101L))
                .put("createdAtMs", System.currentTimeMillis() - 1000L));
        });

        MediaScanner scanner = new MediaScanner() {
            @Override public MediaBaseline captureBaseline() {
                return new MediaBaseline(baseMs, Collections.singleton(101L));
            }
            @Override public List<DiscoveredImage> findNewImagesSince(MediaBaseline baseline, long timeoutMs) {
                long sec = baseline.timestampSeconds + 2L;
                // Includes old duplicate bytes (must be rejected by SHA-256) + new Scene 2 bytes!
                return Arrays.asList(
                    new DiscoveredImage(201L, null, "old_dup.png", "image/png", scene1Bytes.length,
                        sec, sec, sec * 1000L, false, () -> new ByteArrayInputStream(scene1Bytes)),
                    new DiscoveredImage(202L, null, "scene2_real.png", "image/png", scene2Bytes.length,
                        sec + 1L, sec + 1L, (sec + 1L) * 1000L, false, () -> new ByteArrayInputStream(scene2Bytes))
                );
            }
        };

        StubDriver driver = new StubDriver("com.facebook.stella");
        ArtifactVerifier verifier = validImageVerifier();
        MetaAiStepAutomation auto = new MetaAiStepAutomation(
            repo, driver, verifier, grantedController(), scanner,
            new ImageArtifactImporter(null, repo, verifier), 40L, 40L, 40L, 0L
        );

        StepOutcome outcome = auto.execute(projectId);
        assertEquals("Expected COMPLETED after recovering Scene 2 without re-clicking Save",
            StepOutcome.Type.COMPLETED, outcome.type);
        assertTrue("Must never re-enter prompt on interrupted download recovery", driver.setTextValues.isEmpty());
        assertEquals(2, repo.loadWorkflowArtifacts(projectId).getJSONArray("generatedImages").length());
        assertFalse(repo.loadWorkflowArtifacts(projectId).has("metaAiPendingDownload"));
    }

    @Test
    public void viewerControlUnitChecksRecognizeConfirmedImageEditLayoutAndRejectUnsafeNodes() {
        List<UiElementInfo> confirmed = Arrays.asList(
            closeXButton(),
            imageEditTitle(),
            overflowDotsButton("com.facebook.stella:id/more", "More options", "\u22ee", true),
            new UiElementInfo("edit_img", "android.widget.ImageView", "Generated image", "", "",
                false, false, false, true, 40, 260, 1040, 1460)
        );
        assertTrue(MetaAiViewerControls.isImageEditScreen(confirmed));
        assertTrue(MetaAiViewerControls.isViewer(confirmed));
        assertNotNull(MetaAiViewerControls.findImageEditCloseButton(confirmed));
        assertNotNull(MetaAiViewerControls.findImageEditOverflowButton(confirmed));
        assertFalse(MetaAiViewerControls.isImageEditOverflowMenuOpen(confirmed));

        List<UiElementInfo> popup = Arrays.asList(
            closeXButton(),
            imageEditTitle(),
            new UiElementInfo("", "android.widget.TextView", "", "Save", "",
                false, false, false, true, 660, 212, 1020, 312),
            new UiElementInfo("", "android.widget.TextView", "", "Copy", "",
                false, false, false, true, 660, 316, 1020, 416),
            new UiElementInfo("", "android.widget.TextView", "", "Share", "",
                false, false, false, true, 660, 420, 1020, 520)
        );
        assertTrue(MetaAiViewerControls.isImageEditOverflowMenuOpen(popup));
        UiElementInfo saveOpt = MetaAiViewerControls.findImageEditOverflowSaveOption(popup);
        assertNotNull(saveOpt);
        assertEquals("Save", saveOpt.text);

        // Unrelated "Save draft" outside popup must NEVER match Save!
        List<UiElementInfo> unsafe = Collections.singletonList(
            new UiElementInfo("", "android.widget.Button", "", "Save draft", "",
                true, false, false, true, 660, 212, 1020, 312)
        );
        assertNull(MetaAiViewerControls.findImageEditOverflowSaveOption(unsafe));
        assertFalse(MetaAiViewerControls.isImageEditOverflowMenuOpen(unsafe));
    }

    @Test
    public void verifiesVersion1543EngineV1028AndMandatoryCiGateIncludesV1543Suite() throws Exception {
        assertEquals(1544, JarvisVersionInfo.DEFAULT_PACKAGE_VERSION_CODE);
        assertEquals("1.0.1544", JarvisVersionInfo.DEFAULT_PACKAGE_VERSION_NAME);
        assertEquals("V1028", JarvisVersionInfo.ENGINE_VERSION);
        assertEquals(1028, JarvisVersionInfo.ENGINE_CODE);

        File root = resolveProjectRoot();
        String yml = new String(Files.readAllBytes(new File(root, ".github/workflows/android.yml").toPath()),
            StandardCharsets.UTF_8);
        assertTrue(yml.contains("MetaAiV1543ImageEditOverflowSaveTest"));
        assertTrue(yml.contains("1544"));
        String gradle = new String(Files.readAllBytes(new File(root, "app/build.gradle").toPath()),
            StandardCharsets.UTF_8);
        assertTrue(gradle.contains("getOrElse('1544')"));
    }

    private static UiElementInfo closeXButton() {
        return new UiElementInfo("com.facebook.stella:id/close_btn", "android.widget.ImageButton",
            "Close", "", "", true, false, false, true, 24, 108, 120, 204);
    }

    private static UiElementInfo imageEditTitle() {
        return new UiElementInfo("com.facebook.stella:id/toolbar_title", "android.widget.TextView",
            "", "Image edit", "", false, false, false, true, 160, 118, 540, 194);
    }

    private static UiElementInfo overflowDotsButton(String id, String desc, String text, boolean clickable) {
        return new UiElementInfo(id, "android.widget.ImageButton", desc, text, "",
            clickable, false, false, true, 948, 108, 1044, 204);
    }

    private static UiElementInfo headerNode(String title) {
        return new UiElementInfo("com.facebook.stella:id/chat_title", "android.widget.TextView", "", title, "",
            false, false, false, true, 160, 48, 860, 108);
    }

    private static UiElementInfo historyList() {
        return new UiElementInfo("com.facebook.stella:id/conversation_history_list", "android.view.View",
            "", "", "", false, false, true, true, 0, 120, 1080, 2100);
    }

    private static UiElementInfo promptView(String preview, String raw, int l, int t, int b) {
        return new UiElementInfo("", "android.view.View", preview, "", "",
            false, false, false, true, l, t, 940, b, false,
            null, false, false, "", MetaAiMessageReadback.capture(null, raw), false);
    }

    private static UiElementInfo mediaItem(String id, int l, int t, int r, int b) {
        return new UiElementInfo(id, "android.view.View", "", "", "",
            true, false, false, true, l, t, r, b);
    }

    private static UiElementInfo imageLabel(String desc, int l, int t, int r, int b) {
        return new UiElementInfo("", "android.view.View", desc, "", "",
            false, false, false, true, l, t, r, b);
    }

    private static UiElementInfo replyComposer() {
        return new UiElementInfo("", "android.widget.EditText", "Reply\u2026", "", "",
            true, true, false, true, 40, 2110, 920, 2240, false,
            null, false, false, "", null, false);
    }

    private static UiElementInfo sendButton() {
        return new UiElementInfo("com.facebook.stella:id/send", "android.widget.ImageButton",
            "Send", "", "", true, false, false, true, 932, 2120, 1040, 2230);
    }

    private static void seedProject(ProjectRepository repo, String projectId, List<String> prompts,
                                    int verifiedCount) throws Exception {
        repo.saveProject(projectId, "V1543 Image Edit Project", String.join("\n\n", prompts),
            "voiceover.mp3", "audio/mpeg", "real-voice-bytes".getBytes(StandardCharsets.UTF_8));
        JSONArray segArr = new JSONArray();
        JSONArray promptArr = new JSONArray();
        JSONArray animArr = new JSONArray();
        for (String p : prompts) {
            segArr.put(p);
            promptArr.put(p);
            animArr.put("Subtle pan across " + p);
        }
        repo.updateWorkflowArtifacts(projectId, art -> {
            art.put("sceneSegments", segArr);
            art.put("chatgptImagePrompts", promptArr);
            art.put("chatgptImagePromptsVerified", true);
            art.put("chatgptAnimationPrompts", animArr);
            art.put("chatgptAnimationPromptsVerified", true);
            art.put("metaAiPromptCount", prompts.size());
        });
        if (verifiedCount > 0) {
            ImageArtifactImporter importer = new ImageArtifactImporter(null, repo, validImageVerifier());
            for (int i = 0; i < verifiedCount; i++) {
                byte[] bytes = ("verified-scene-" + (i + 1) + "-" + projectId).getBytes(StandardCharsets.UTF_8);
                long id = 101L + i;
                importer.importAndVerifyImages(projectId, Collections.singletonList(
                    new ImageArtifactImporter.ImageImportCandidate(
                        null, "scene_" + (i + 1) + ".png", ImageArtifactImporter.SOURCE_MEDIASTORE_AUTOSAVE,
                        id, 1_700_000_001L + i, () -> new ByteArrayInputStream(bytes)
                    )
                ));
            }
            repo.updateWorkflowArtifacts(projectId, art -> art.put("metaAiNextPromptIndex", verifiedCount));
        }
    }

    private static ArtifactVerifier validImageVerifier() {
        return new ArtifactVerifier(new MediaProbe() {
            @Override public ImageProbeResult inspectImage(File file) {
                return new ImageProbeResult(true, 1024, 1024, "image/png", "ok");
            }
            @Override public VideoProbeResult inspectVideo(File file) {
                return new VideoProbeResult(false, false, false, 0L, 0, 0, "", "");
            }
        });
    }

    private static MediaPermissionController grantedController() {
        return new MediaPermissionController() {
            @Override public PermissionStatus checkStatus() { return PermissionStatus.FULL_GRANTED; }
            @Override public boolean requestPermission() { return true; }
        };
    }

    private static File resolveProjectRoot() {
        File dir = new File(".").getAbsoluteFile();
        for (int i = 0; i < 6 && dir != null; i++) {
            if (new File(dir, "app/build.gradle").exists()) return dir;
            dir = dir.getParentFile();
        }
        return new File(".");
    }

    private static class StubDriver implements AutomationDriver {
        final String pkg;
        final List<String> setTextValues = new ArrayList<>();

        StubDriver(String pkg) { this.pkg = pkg; }

        @Override public boolean isAccessibilityRegistered() { return true; }
        @Override public boolean isAccessibilityConnected() { return true; }
        @Override public boolean supportsAdaptiveUiActions() { return true; }
        @Override public boolean launchApp(String targetAlias) { return true; }
        @Override public boolean launchUrl(String url, String targetAlias) { return true; }
        @Override public boolean isKeyboardVisible() { return false; }
        @Override public ActionOutcome dismissTargetKeyboard(String targetAlias) { return ActionOutcome.success("kb", pkg); }
        @Override public ActionOutcome waitForForeground(String targetAlias, long timeoutMs) { return inspectScreen(targetAlias); }
        @Override public ActionOutcome inspectScreen(String targetAlias) {
            return ActionOutcome.inspection("empty", pkg, Collections.emptyList());
        }
        @Override public ActionOutcome setText(String viewId, String contentDesc, String text, String value, String targetAlias) {
            setTextValues.add(value);
            return ActionOutcome.success("set", pkg);
        }
        @Override public ActionOutcome click(String viewId, String contentDesc, String text, String targetAlias) {
            return ActionOutcome.success("click", pkg);
        }
        @Override public ActionOutcome scroll(String direction, String targetAlias) { return ActionOutcome.success("scroll", pkg); }
        @Override public ActionOutcome swipe(String direction, String targetAlias) { return ActionOutcome.success("swipe", pkg); }
        @Override public ActionOutcome goBack(String targetAlias) { return ActionOutcome.success("back", pkg); }
        @Override public ActionOutcome tapAt(float x, float y, String targetAlias) { return ActionOutcome.success("tap", pkg); }
        @Override public ActionOutcome captureVisibleResponse(String targetAlias) { return ActionOutcome.capture("ok", pkg, ""); }
        @Override public String getVerifiedPackage(String targetAlias) { return "meta_ai".equals(targetAlias) ? pkg : ""; }
        @Override public String getObservedForegroundPackage() { return pkg; }
    }
}
