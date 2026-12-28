package com.jarvis.ai;

import static org.junit.Assert.*;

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
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

/**
 * JARVIS V1540 regression suite for persisted Meta AI Send checkpoint recovery,
 * legacy pre-V1538 APK-update consistency, collapsed/expanded prompt verification,
 * exact current-scene image association, and complete V1540 live diagnostic tracing.
 */
public class MetaAiV1540PersistedCheckpointRecoveryTest {

    private static final String SHARED_PREFIX =
        "Create a clean 16:9 landscape editorial infographic on a pure white background illustrating";

    @Rule
    public TemporaryFolder tempFolder = new TemporaryFolder();

    @Test
    public void reproducesPreV1538Legacy132SceneCollapsedPromptAndBottomAnchoredExpansionReconcilesAndAdvancesToScene3()
            throws Exception {
        String projectId = "v1540_legacy_132_collapsed_recovery";
        List<String> prompts = build132Prompts();
        String scene2Prompt = prompts.get(1);
        String legacyDriftedPrompt = scene2Prompt.replace(" illustrating ", "\u00a0illustrating\n ");

        File root = tempFolder.newFolder("legacy_repo_1");
        ProjectRepository initialRepo = new ProjectRepository(root);
        seedProjectWithScene1Verified(root, initialRepo, projectId, prompts);
        // Simulate pre-V1538 serialized inconsistent checkpoint:
        // stale Scene 1 pending pointer + Scene 2 sendAttempt using legacy "promptText" key & NBSP/newline drift.
        initialRepo.updateWorkflowArtifacts(projectId, art -> {
            art.put("metaAiPendingPromptIndex", 0);
            art.put("metaAiPendingPromptText", prompts.get(0));
            art.put("metaAiSendAttempt", new JSONObject()
                .put("sceneIndex", 1)
                .put("promptText", legacyDriftedPrompt)
                .put("createdAtMs", 1_700_000_000_000L));
            art.put("metaAiScenes", new JSONArray()
                .put(new JSONObject().put("sceneNumber", 1).put("checkpoint", MetaAiStepAutomation.CHECKPOINT_IMAGE_VERIFIED))
                .put(new JSONObject().put("sceneNumber", 2).put("checkpoint", MetaAiStepAutomation.CHECKPOINT_PROMPT_PENDING)));
        });

        // Reopen repository from disk to simulate APK update / process restart.
        ProjectRepository upgradedRepo = new ProjectRepository(root);
        ArtifactVerifier verifier = validImageVerifier();
        ImageArtifactImporter importer = new ImageArtifactImporter(null, upgradedRepo, verifier);

        UiElementInfo replyClosed = emptyReplyClosed();
        // Collapsed Scene 2 bubble (bottom-anchored at y=680).
        UiElementInfo collapsed = nativeReadback(SHARED_PREFIX + "\u2026", 180, 520, 930, 680);
        // When expanded, top shifts UP by 220px (520 -> 300) while bottom stays anchored at 680.
        // Old Math.abs(exact.top - collapsed.top) > 64 rejected this exact bubble!
        UiElementInfo expanded = nativeReadback(scene2Prompt, 180, 300, 930, 680);
        UiElementInfo scene2Card = new UiElementInfo(
            "img_s2", "android.widget.ImageView", "Generated image", "", "",
            true, false, false, true, 40, 720, 1040, 1280
        );
        List<UiElementInfo> viewer = Arrays.asList(
            new UiElementInfo("viewer_img", "android.widget.ImageView", "Generated image", "", "",
                true, false, false, true, 40, 460, 1040, 1080),
            new UiElementInfo("dl", "android.widget.ImageButton", "Download image", "Download", "",
                true, false, false, true, 820, 110, 920, 210),
            new UiElementInfo("edit", "android.widget.EditText", "", "", "Describe your changes...",
                true, true, false, true, 40, 1900, 1000, 2060)
        );

        final boolean[] isExpanded = new boolean[] { false };
        final boolean[] inViewer = new boolean[] { false };
        final int[] expandTaps = new int[] { 0 };
        final int[] cardTaps = new int[] { 0 };
        StubDriver driver = new StubDriver("com.facebook.stella") {
            @Override
            public ActionOutcome tapAt(float x, float y, String targetAlias) {
                super.tapAt(x, y, targetAlias);
                if (!isExpanded[0] && y >= 500f && y <= 700f) {
                    expandTaps[0]++;
                    isExpanded[0] = true;
                    return ActionOutcome.success("expanded", pkg);
                }
                if (isExpanded[0] && y >= 720f && y <= 1280f) {
                    cardTaps[0]++;
                    inViewer[0] = true;
                    return ActionOutcome.success("opened_viewer", pkg);
                }
                return ActionOutcome.success("tap", pkg);
            }

            @Override
            public ActionOutcome inspectScreen(String targetAlias) {
                if (inViewer[0]) return ActionOutcome.inspection("viewer", pkg, viewer);
                if (isExpanded[0]) {
                    return ActionOutcome.inspection("expanded_with_card", pkg,
                        Arrays.asList(expanded, scene2Card, replyClosed));
                }
                return ActionOutcome.inspection("collapsed_with_card", pkg,
                    Arrays.asList(collapsed, scene2Card, replyClosed));
            }
        };

        List<String> traces = new ArrayList<>();
        MetaAiStepAutomation auto = new MetaAiStepAutomation(
            upgradedRepo, driver, verifier, grantedController(),
            singleFreshScanner(901L, "scene2.png", "v1540-verified-scene-2".getBytes(StandardCharsets.UTF_8)),
            importer, 40L, 40L, 40L, 0L
        );

        StepOutcome outcome = auto.execute(projectId, 1, d -> {
            if (d != null && d.diagnosticEventLog != null && !d.diagnosticEventLog.isEmpty()) {
                traces.add(d.diagnosticEventLog);
            }
        });

        assertEquals("Expected CONTINUE to Scene 3 (got " + outcome.type + ": " + outcome.waitingReason + " / " + outcome.detail + ")",
            StepOutcome.Type.CONTINUE, outcome.type);
        assertTrue("Must never retype/resend already submitted Scene 2", driver.setTextValues.isEmpty());
        assertEquals(1, expandTaps[0]);
        assertEquals(1, cardTaps[0]);
        assertEquals(Collections.singletonList("Download image"), driver.clickedLabels);

        JSONObject saved = upgradedRepo.loadWorkflowArtifacts(projectId);
        assertEquals(2, saved.getInt("metaAiNextPromptIndex"));
        assertEquals(2, saved.getJSONArray("generatedImages").length());
        assertFalse("metaAiSendAttempt must be cleared after verification", saved.has("metaAiSendAttempt"));
        assertFalse("metaAiPendingPromptIndex must be cleared after verification", saved.has("metaAiPendingPromptIndex"));

        String allTraces = String.join("\n", traces);
        String[] requiredEvents = new String[] {
            MetaAiStepAutomation.EVENT_STALE_SEND_CHECKPOINT_FOUND,
            MetaAiStepAutomation.EVENT_CHECKPOINT_CONSISTENCY_CHECKED,
            MetaAiStepAutomation.EVENT_SENT_PROMPT_SEARCH_STARTED,
            MetaAiStepAutomation.EVENT_COLLAPSED_PROMPT_FOUND,
            MetaAiStepAutomation.EVENT_PROMPT_EXPANSION_RESULT,
            MetaAiStepAutomation.EVENT_EXPECTED_PROMPT_MATCH_RESULT,
            MetaAiStepAutomation.EVENT_CURRENT_SCENE_IMAGE_MATCH_RESULT,
            MetaAiStepAutomation.EVENT_CHECKPOINT_RECONCILED,
            MetaAiStepAutomation.EVENT_IMAGE_DOWNLOAD_STARTED,
            MetaAiStepAutomation.EVENT_IMAGE_VERIFIED,
            MetaAiStepAutomation.EVENT_NEXT_SCENE_STARTED
        };
        for (String ev : requiredEvents) {
            assertTrue("Missing V1540 diagnostic event " + ev + " in: " + allTraces, allTraces.contains(ev));
        }
    }

    @Test
    public void manuallyExpandedPromptWrappedByLowerParentContainerAndTopEdgeRecoversWithoutResend()
            throws Exception {
        String projectId = "v1540_manual_expand_parent_shadow";
        List<String> prompts = Arrays.asList(
            SHARED_PREFIX + " scene one sunrise temple courtyard",
            SHARED_PREFIX + " scene two brass lantern marketplace dusk",
            SHARED_PREFIX + " scene three lotus pond stone bridge"
        );
        String scene2 = prompts.get(1);
        File root = tempFolder.newFolder("legacy_repo_2");
        ProjectRepository repo = new ProjectRepository(root);
        seedProjectWithScene1Verified(root, repo, projectId, prompts);
        repo.updateWorkflowArtifacts(projectId, art -> art.put("metaAiSendAttempt",
            new JSONObject().put("sceneIndex", 1).put("prompt", scene2)));

        // Manually expanded bubble starts near status bar (top=60 < 0.06 * 1980=118.8)
        // and its parent wrapper sits 32px lower with truncated text (old exact-bottom check let parent shadow child!).
        UiElementInfo replyClosed = new UiElementInfo(
            "reply", "android.widget.EditText", "", "", "Reply...",
            true, true, false, true, 64, 1980, 1020, 2140
        );
        UiElementInfo parentWrapper = nativeReadback(SHARED_PREFIX + "\u2026", 160, 50, 1020, 562);
        UiElementInfo exactChild = nativeReadback(scene2, 180, 60, 990, 530);
        UiElementInfo scene2Card = new UiElementInfo(
            "img_s2", "android.widget.ImageView", "Generated image", "", "",
            true, false, false, true, 40, 600, 1040, 1180
        );
        List<UiElementInfo> viewer = Arrays.asList(
            new UiElementInfo("viewer_img", "android.widget.ImageView", "Generated image", "", "",
                true, false, false, true, 40, 460, 1040, 1080),
            new UiElementInfo("dl", "android.widget.ImageButton", "Download image", "Download", "",
                true, false, false, true, 820, 110, 920, 210),
            new UiElementInfo("edit", "android.widget.EditText", "", "", "Describe your changes...",
                true, true, false, true, 40, 1900, 1000, 2060)
        );

        final boolean[] inViewer = new boolean[] { false };
        StubDriver driver = new StubDriver("com.facebook.stella") {
            @Override
            public ActionOutcome tapAt(float x, float y, String targetAlias) {
                super.tapAt(x, y, targetAlias);
                if (y >= 600f && y <= 1180f) inViewer[0] = true;
                return ActionOutcome.success("tap", pkg);
            }

            @Override
            public ActionOutcome inspectScreen(String targetAlias) {
                if (inViewer[0]) return ActionOutcome.inspection("viewer", pkg, viewer);
                return ActionOutcome.inspection("manual_expanded", pkg,
                    Arrays.asList(parentWrapper, exactChild, scene2Card, replyClosed));
            }
        };

        ArtifactVerifier verifier = validImageVerifier();
        MetaAiStepAutomation auto = new MetaAiStepAutomation(
            repo, driver, verifier, grantedController(),
            singleFreshScanner(902L, "scene2_manual.png", "v1540-manual-scene-2".getBytes(StandardCharsets.UTF_8)),
            new ImageArtifactImporter(null, repo, verifier), 40L, 40L, 40L, 0L
        );

        StepOutcome outcome = auto.execute(projectId);
        assertEquals("Expected CONTINUE after manual expand recovery (got " + outcome.waitingReason + ": " + outcome.detail + ")",
            StepOutcome.Type.CONTINUE, outcome.type);
        assertTrue(driver.setTextValues.isEmpty());
        assertEquals(2, repo.loadWorkflowArtifacts(projectId).getInt("metaAiNextPromptIndex"));
        assertFalse(repo.loadWorkflowArtifacts(projectId).has("metaAiSendAttempt"));
    }

    @Test
    public void rejectsMismatchedImageAboveCurrentPromptAndPreservesDuplicateSendProtection() throws Exception {
        String projectId = "v1540_mismatched_image_guard";
        List<String> prompts = Arrays.asList(
            SHARED_PREFIX + " scene one mountain peak",
            SHARED_PREFIX + " scene two coastal lighthouse",
            SHARED_PREFIX + " scene three desert canyon"
        );
        File root = tempFolder.newFolder("legacy_repo_3");
        ProjectRepository repo = new ProjectRepository(root);
        seedProjectWithScene1Verified(root, repo, projectId, prompts);
        repo.updateWorkflowArtifacts(projectId, art -> art.put("metaAiSendAttempt",
            new JSONObject().put("sceneIndex", 1).put("prompt", prompts.get(1))));

        // Old Scene 1 image sits ABOVE Scene 2 collapsed bubble; Scene 2 expands to Scene 3 (wrong prompt!).
        UiElementInfo oldCardAbove = new UiElementInfo(
            "old_card", "android.widget.ImageView", "Generated image", "", "",
            true, false, false, true, 40, 140, 1040, 520
        );
        UiElementInfo collapsed = nativeReadback(SHARED_PREFIX + "\u2026", 180, 560, 930, 720);
        UiElementInfo wrongExpanded = nativeReadback(prompts.get(2), 180, 380, 930, 720);

        final boolean[] expanded = new boolean[] { false };
        StubDriver driver = new StubDriver("com.facebook.stella") {
            @Override
            public ActionOutcome tapAt(float x, float y, String targetAlias) {
                super.tapAt(x, y, targetAlias);
                expanded[0] = true;
                return ActionOutcome.success("expanded_wrong", pkg);
            }

            @Override
            public ActionOutcome inspectScreen(String targetAlias) {
                return ActionOutcome.inspection("screen", pkg,
                    Arrays.asList(oldCardAbove, expanded[0] ? wrongExpanded : collapsed, emptyReplyClosed()));
            }
        };

        ArtifactVerifier verifier = validImageVerifier();
        MetaAiStepAutomation auto = new MetaAiStepAutomation(
            repo, driver, verifier, grantedController(),
            singleFreshScanner(903L, "wrong.png", "wrong-scene-image".getBytes(StandardCharsets.UTF_8)),
            new ImageArtifactImporter(null, repo, verifier), 40L, 40L, 40L, 0L
        );

        StepOutcome outcome = auto.execute(projectId);
        assertEquals(StepOutcome.Type.WAITING_USER, outcome.type);
        assertEquals("META_AI_SEND_NOT_CONFIRMED", outcome.waitingReason);
        assertTrue("Must never resend on mismatched prompt", driver.setTextValues.isEmpty());
        assertTrue("Must never download unrelated image", driver.clickedLabels.isEmpty());
        assertTrue("Diagnostics must report exact rejection cause",
            outcome.detail.contains("Expansion=EXPAND_FAILED_OTHER_SCENE")
                && outcome.detail.contains("Composer=EMPTY")
                && outcome.detail.contains("Keyboard=CLOSED"));
        assertNotNull(repo.loadWorkflowArtifacts(projectId).optJSONObject("metaAiSendAttempt"));
        assertEquals(1, repo.loadWorkflowArtifacts(projectId).getJSONArray("generatedImages").length());
    }

    @Test
    public void ambiguousEmptyComposerRepeatedResumeNeverResendsAndReportsPreciseDiagnostics() throws Exception {
        String projectId = "v1540_ambiguous_repeated_resume";
        List<String> prompts = Arrays.asList(
            SHARED_PREFIX + " scene one garden path",
            SHARED_PREFIX + " scene two misty pine valley"
        );
        File root = tempFolder.newFolder("legacy_repo_4");
        ProjectRepository repo = new ProjectRepository(root);
        seedProjectWithScene1Verified(root, repo, projectId, prompts);
        repo.updateWorkflowArtifacts(projectId, art -> art.put("metaAiSendAttempt",
            new JSONObject().put("sceneIndex", 1).put("prompt", prompts.get(1))
                .put("visualRetryAttempted", true)));

        StubDriver driver = new StubDriver("com.facebook.stella") {
            @Override
            public ActionOutcome inspectScreen(String targetAlias) {
                return ActionOutcome.inspection("empty_ambiguous", pkg,
                    Collections.singletonList(emptyReplyClosed()));
            }
        };

        ArtifactVerifier verifier = validImageVerifier();
        MetaAiStepAutomation auto = new MetaAiStepAutomation(
            repo, driver, verifier, grantedController(),
            singleFreshScanner(904L, "unused.png", "unused".getBytes(StandardCharsets.UTF_8)),
            new ImageArtifactImporter(null, repo, verifier), 40L, 40L, 40L, 0L
        );

        for (int attempt = 0; attempt < 3; attempt++) {
            StepOutcome outcome = auto.execute(projectId, attempt, null);
            assertEquals(StepOutcome.Type.WAITING_USER, outcome.type);
            assertEquals("META_AI_SEND_NOT_CONFIRMED", outcome.waitingReason);
            assertTrue(outcome.detail.contains("Prompt=NOT_VISIBLE"));
            assertTrue(outcome.detail.contains("RetryAttempted=true"));
            assertTrue(outcome.detail.contains("Composer=EMPTY"));
            assertTrue(outcome.detail.contains("Keyboard=CLOSED"));
        }
        assertTrue("Repeated Resume must never resend blindly", driver.setTextValues.isEmpty());
        assertTrue("Repeated Resume must never tap Send blindly", driver.tapCoordinates.isEmpty());
        assertEquals(1, repo.loadWorkflowArtifacts(projectId).getJSONArray("generatedImages").length());
    }

    @Test
    public void contradictorySendAttemptAndPendingPromptReconcilesWithoutResend() throws Exception {
        String projectId = "v1540_contradictory_checkpoints";
        List<String> prompts = Arrays.asList(
            SHARED_PREFIX + " scene one harbor dawn",
            SHARED_PREFIX + " scene two wooden fishing boat",
            SHARED_PREFIX + " scene three calm evening bay"
        );
        String scene2 = prompts.get(1);
        File root = tempFolder.newFolder("legacy_repo_5");
        ProjectRepository repo = new ProjectRepository(root);
        seedProjectWithScene1Verified(root, repo, projectId, prompts);
        repo.updateWorkflowArtifacts(projectId, art -> {
            art.put("metaAiPendingPromptIndex", 1);
            art.put("metaAiPendingPromptText", scene2);
            art.put("metaAiSendAttempt", new JSONObject().put("sceneIndex", 1).put("prompt", scene2));
        });

        UiElementInfo exact = nativeReadback(scene2, 180, 320, 930, 520);
        UiElementInfo card = new UiElementInfo("c2", "android.widget.ImageView", "Generated image", "", "",
            true, false, false, true, 40, 560, 1040, 1140);
        List<UiElementInfo> viewer = Arrays.asList(
            new UiElementInfo("v", "android.widget.ImageView", "Generated image", "", "",
                true, false, false, true, 40, 460, 1040, 1080),
            new UiElementInfo("dl", "android.widget.ImageButton", "Download image", "Download", "",
                true, false, false, true, 820, 110, 920, 210),
            new UiElementInfo("e", "android.widget.EditText", "", "", "Describe your changes...",
                true, true, false, true, 40, 1900, 1000, 2060)
        );
        final boolean[] inViewer = new boolean[] { false };
        StubDriver driver = new StubDriver("com.facebook.stella") {
            @Override
            public ActionOutcome tapAt(float x, float y, String targetAlias) {
                super.tapAt(x, y, targetAlias);
                inViewer[0] = true;
                return ActionOutcome.success("open", pkg);
            }

            @Override
            public ActionOutcome inspectScreen(String targetAlias) {
                return ActionOutcome.inspection("ok", pkg,
                    inViewer[0] ? viewer : Arrays.asList(exact, card, emptyReplyClosed()));
            }
        };

        List<String> traces = new ArrayList<>();
        ArtifactVerifier verifier = validImageVerifier();
        MetaAiStepAutomation auto = new MetaAiStepAutomation(
            repo, driver, verifier, grantedController(),
            singleFreshScanner(905L, "scene2_contra.png", "v1540-contra-scene-2".getBytes(StandardCharsets.UTF_8)),
            new ImageArtifactImporter(null, repo, verifier), 40L, 40L, 40L, 0L
        );
        StepOutcome outcome = auto.execute(projectId, 0, d -> {
            if (d != null && d.diagnosticEventLog != null) traces.add(d.diagnosticEventLog);
        });
        assertEquals(StepOutcome.Type.CONTINUE, outcome.type);
        assertTrue(driver.setTextValues.isEmpty());
        String trace = String.join("\n", traces);
        assertTrue(trace.contains(MetaAiStepAutomation.EVENT_STALE_SEND_CHECKPOINT_FOUND));
        assertTrue(trace.contains(MetaAiStepAutomation.EVENT_CHECKPOINT_RECONCILED));
        assertEquals(2, repo.loadWorkflowArtifacts(projectId).getInt("metaAiNextPromptIndex"));
        assertFalse(repo.loadWorkflowArtifacts(projectId).has("metaAiSendAttempt"));
    }

    @Test
    public void unsentExactDraftWithUnretriedSendAttemptRecoversSendOnceSafely() throws Exception {
        String projectId = "v1540_unsent_exact_draft_retry";
        List<String> prompts = Arrays.asList(
            SHARED_PREFIX + " scene one ancient archway",
            SHARED_PREFIX + " scene two sunlit library hall",
            SHARED_PREFIX + " scene three observatory dome"
        );
        String scene2 = prompts.get(1);
        File root = tempFolder.newFolder("legacy_repo_6");
        ProjectRepository repo = new ProjectRepository(root);
        seedProjectWithScene1Verified(root, repo, projectId, prompts);
        // Legacy sendAttempt using "promptText" key, never retried yet.
        repo.updateWorkflowArtifacts(projectId, art -> art.put("metaAiSendAttempt",
            new JSONObject().put("sceneIndex", 1).put("promptText", scene2)));

        UiElementInfo draft = new UiElementInfo(
            "reply", "android.widget.EditText", "", "", "Reply...",
            true, true, false, true, 40, 1980, 920, 2140, false,
            null, false, false, "", MetaAiMessageReadback.capture(scene2, null), true
        );
        UiElementInfo sendBtn = new UiElementInfo(
            "meta:id/send", "android.widget.ImageButton", "Send", "", "",
            true, false, false, true, 930, 2010, 1030, 2110
        );
        UiElementInfo exact = nativeReadback(scene2, 180, 320, 930, 520);
        UiElementInfo card = new UiElementInfo("c2", "android.widget.ImageView", "Generated image", "", "",
            true, false, false, true, 40, 560, 1040, 1140);
        List<UiElementInfo> viewer = Arrays.asList(
            new UiElementInfo("v", "android.widget.ImageView", "Generated image", "", "",
                true, false, false, true, 40, 460, 1040, 1080),
            new UiElementInfo("dl", "android.widget.ImageButton", "Download image", "Download", "",
                true, false, false, true, 820, 110, 920, 210),
            new UiElementInfo("e", "android.widget.EditText", "", "", "Describe your changes...",
                true, true, false, true, 40, 1900, 1000, 2060)
        );
        final boolean[] sent = new boolean[] { false };
        final boolean[] inViewer = new boolean[] { false };
        StubDriver driver = new StubDriver("com.facebook.stella") {
            @Override
            public ActionOutcome click(String viewId, String contentDesc, String text, String targetAlias) {
                super.click(viewId, contentDesc, text, targetAlias);
                if ("meta:id/send".equals(viewId)) sent[0] = true;
                return ActionOutcome.success("ok", pkg);
            }

            @Override
            public ActionOutcome tapAt(float x, float y, String targetAlias) {
                super.tapAt(x, y, targetAlias);
                if (sent[0]) inViewer[0] = true;
                return ActionOutcome.success("tap", pkg);
            }

            @Override
            public ActionOutcome inspectScreen(String targetAlias) {
                if (inViewer[0]) return ActionOutcome.inspection("viewer", pkg, viewer);
                if (sent[0]) return ActionOutcome.inspection("sent", pkg, Arrays.asList(exact, card, emptyReplyClosed()));
                return ActionOutcome.inspection("draft", pkg, Arrays.asList(draft, sendBtn));
            }
        };

        ArtifactVerifier verifier = validImageVerifier();
        MetaAiStepAutomation auto = new MetaAiStepAutomation(
            repo, driver, verifier, grantedController(),
            singleFreshScanner(906L, "scene2_retry.png", "v1540-retry-scene-2".getBytes(StandardCharsets.UTF_8)),
            new ImageArtifactImporter(null, repo, verifier), 40L, 40L, 40L, 0L
        );

        StepOutcome outcome = auto.execute(projectId);
        assertEquals(StepOutcome.Type.CONTINUE, outcome.type);
        assertTrue("Must not retype existing exact draft", driver.setTextValues.isEmpty());
        assertTrue(driver.clickedLabels.contains("Send"));
        assertTrue(driver.clickedLabels.contains("Download image"));
        assertEquals(2, repo.loadWorkflowArtifacts(projectId).getInt("metaAiNextPromptIndex"));
        assertFalse(repo.loadWorkflowArtifacts(projectId).has("metaAiSendAttempt"));
    }

    @Test
    public void interruptedDownloadCheckpointAfterReconciliationResumesWithoutRegenerating() throws Exception {
        String projectId = "v1540_interrupted_download";
        List<String> prompts = Arrays.asList(
            SHARED_PREFIX + " scene one forest clearing",
            SHARED_PREFIX + " scene two winding river bend",
            SHARED_PREFIX + " scene three rocky shoreline"
        );
        File root = tempFolder.newFolder("legacy_repo_7");
        ProjectRepository repo = new ProjectRepository(root);
        seedProjectWithScene1Verified(root, repo, projectId, prompts);
        long baseMs = 2_400_000_000_000L;
        repo.updateWorkflowArtifacts(projectId, art -> {
            art.put("metaAiSendAttempt", new JSONObject().put("sceneIndex", 1).put("prompt", prompts.get(1)));
            art.put("metaAiPendingDownload", new JSONObject()
                .put("sceneIndex", 1)
                .put("timestampMs", baseMs)
                .put("snapshotComplete", true)
                .put("existingIds", new JSONArray().put(101L))
                .put("createdAtMs", System.currentTimeMillis() - 3000L));
        });

        StubDriver driver = new StubDriver("com.facebook.stella");
        ArtifactVerifier verifier = validImageVerifier();
        MetaAiStepAutomation auto = new MetaAiStepAutomation(
            repo, driver, verifier, grantedController(),
            singleFreshScanner(907L, "scene2_dl.png", "v1540-interrupted-dl-scene-2".getBytes(StandardCharsets.UTF_8), baseMs),
            new ImageArtifactImporter(null, repo, verifier), 40L, 40L, 40L, 0L
        );

        StepOutcome outcome = auto.execute(projectId);
        assertEquals(StepOutcome.Type.CONTINUE, outcome.type);
        assertTrue(driver.setTextValues.isEmpty());
        assertTrue(driver.tapCoordinates.isEmpty());
        JSONObject saved = repo.loadWorkflowArtifacts(projectId);
        assertEquals(2, saved.getInt("metaAiNextPromptIndex"));
        assertFalse(saved.has("metaAiSendAttempt"));
        assertFalse(saved.has("metaAiPendingDownload"));
    }

    @Test
    public void verifiesVersion1540EngineV1028AndMandatoryCiGateIncludesV1540Suite() throws Exception {
        assertEquals(1541, JarvisVersionInfo.DEFAULT_PACKAGE_VERSION_CODE);
        assertEquals("1.0.1541", JarvisVersionInfo.DEFAULT_PACKAGE_VERSION_NAME);
        assertEquals("V1028", JarvisVersionInfo.ENGINE_VERSION);
        assertEquals(1028, JarvisVersionInfo.ENGINE_CODE);

        File root = resolveProjectRoot();
        String yml = new String(Files.readAllBytes(new File(root, ".github/workflows/android.yml").toPath()),
            StandardCharsets.UTF_8);
        assertTrue(yml.contains("MetaAiV1540PersistedCheckpointRecoveryTest"));
        assertTrue(yml.contains("1541"));
        assertTrue(new String(Files.readAllBytes(new File(root, "app/build.gradle").toPath()),
            StandardCharsets.UTF_8).contains("getOrElse('1541')"));
    }

    private static List<String> build132Prompts() {
        List<String> list = new ArrayList<>(132);
        for (int i = 1; i <= 132; i++) {
            list.add(SHARED_PREFIX + " unique historical diagram scene number " + i + " with balanced flat lighting");
        }
        return list;
    }

    private static void seedProjectWithScene1Verified(File root, ProjectRepository repo, String projectId, List<String> prompts)
            throws Exception {
        repo.saveProject(projectId, "V1540 Legacy Project", String.join("\n\n", prompts),
            "voiceover.mp3", "audio/mpeg", "real-voice-bytes".getBytes(StandardCharsets.UTF_8));
        JSONArray segArr = new JSONArray();
        JSONArray promptArr = new JSONArray();
        JSONArray animArr = new JSONArray();
        for (String p : prompts) {
            segArr.put(p);
            promptArr.put(p);
            animArr.put("Gentle zoom on " + p);
        }
        repo.updateWorkflowArtifacts(projectId, art -> {
            art.put("sceneSegments", segArr);
            art.put("chatgptImagePrompts", promptArr);
            art.put("chatgptImagePromptsVerified", true);
            art.put("chatgptAnimationPrompts", animArr);
            art.put("chatgptAnimationPromptsVerified", true);
            art.put("metaAiPromptCount", prompts.size());
        });
        ImageArtifactImporter importer = new ImageArtifactImporter(null, repo, validImageVerifier());
        byte[] bytes = ("verified-scene-1-" + projectId).getBytes(StandardCharsets.UTF_8);
        importer.importAndVerifyImages(projectId, Collections.singletonList(
            new ImageArtifactImporter.ImageImportCandidate(
                null, "scene_1.png", ImageArtifactImporter.SOURCE_MEDIASTORE_AUTOSAVE,
                101L, 1_700_000_001L, () -> new ByteArrayInputStream(bytes)
            )
        ));
        repo.updateWorkflowArtifacts(projectId, art -> art.put("metaAiNextPromptIndex", 1));
    }

    private static UiElementInfo emptyReplyClosed() {
        return new UiElementInfo("reply", "android.widget.EditText", "", "", "Reply...",
            true, true, false, true, 40, 1980, 1040, 2140, false,
            null, false, false, "", null, false);
    }

    private static UiElementInfo nativeReadback(String raw, int l, int t, int r, int b) {
        String preview = raw.length() > 63 ? raw.substring(0, 60) + "..." : raw;
        return new UiElementInfo("sent", "android.widget.TextView", "", preview, "",
            true, false, false, true, l, t, r, b, false,
            null, false, false, "", MetaAiMessageReadback.capture(raw, null), false);
    }

    private static MediaScanner singleFreshScanner(long id, String name, byte[] bytes) {
        return singleFreshScanner(id, name, bytes, 2_400_000_000_000L);
    }

    private static MediaScanner singleFreshScanner(long id, String name, byte[] bytes, long baseMs) {
        return new MediaScanner() {
            @Override
            public MediaBaseline captureBaseline() {
                return new MediaBaseline(baseMs, Collections.singleton(101L));
            }

            @Override
            public List<DiscoveredImage> findNewImagesSince(MediaBaseline baseline, long timeoutMs) {
                long sec = baseline.timestampSeconds + 2L;
                return Collections.singletonList(new DiscoveredImage(
                    id, null, name, "image/png", bytes.length,
                    sec, sec, sec * 1000L, false, () -> new ByteArrayInputStream(bytes)
                ));
            }
        };
    }

    private static ArtifactVerifier validImageVerifier() {
        return new ArtifactVerifier(new MediaProbe() {
            @Override
            public ImageProbeResult inspectImage(File file) {
                return new ImageProbeResult(true, 1024, 1024, "image/png", "ok");
            }

            @Override
            public VideoProbeResult inspectVideo(File file) {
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
        File cwd = new File("").getAbsoluteFile();
        if (new File(cwd, "index.html").isFile()) return cwd;
        File parent = cwd.getParentFile();
        if (parent != null && new File(parent, "index.html").isFile()) return parent;
        return cwd;
    }

    private static class StubDriver implements AutomationDriver {
        final String pkg;
        final List<String> setTextValues = new ArrayList<>();
        final List<String> clickedLabels = new ArrayList<>();
        final List<float[]> tapCoordinates = new ArrayList<>();

        StubDriver(String pkg) { this.pkg = pkg; }

        @Override public boolean isAccessibilityRegistered() { return true; }
        @Override public boolean isAccessibilityConnected() { return true; }
        @Override public boolean supportsAdaptiveUiActions() { return true; }
        @Override public boolean launchApp(String targetAlias) { return true; }
        @Override public boolean launchUrl(String url, String targetAlias) { return true; }
        @Override public boolean isKeyboardVisible() { return false; }
        @Override public ActionOutcome dismissTargetKeyboard(String targetAlias) { return ActionOutcome.success("ok", pkg); }
        @Override public ActionOutcome waitForForeground(String targetAlias, long timeoutMs) { return inspectScreen(targetAlias); }
        @Override public ActionOutcome inspectScreen(String targetAlias) {
            return ActionOutcome.inspection("ok", pkg, Collections.singletonList(emptyReplyClosed()));
        }
        @Override public ActionOutcome setText(String viewId, String contentDesc, String text, String inputText, String targetAlias) {
            setTextValues.add(inputText);
            return ActionOutcome.success("ok", pkg);
        }
        @Override public ActionOutcome click(String viewId, String contentDesc, String text, String targetAlias) {
            clickedLabels.add(!contentDesc.isEmpty() ? contentDesc : text);
            return ActionOutcome.success("ok", pkg);
        }
        @Override public ActionOutcome scroll(String direction, String targetAlias) { return ActionOutcome.success("ok", pkg); }
        @Override public ActionOutcome swipe(String direction, String targetAlias) { return ActionOutcome.success("ok", pkg); }
        @Override public ActionOutcome goBack(String targetAlias) { return ActionOutcome.success("ok", pkg); }
        @Override public ActionOutcome tapAt(float x, float y, String targetAlias) {
            tapCoordinates.add(new float[] { x, y });
            return ActionOutcome.success("ok", pkg);
        }
        @Override public ActionOutcome captureVisibleResponse(String targetAlias) { return ActionOutcome.capture("ok", pkg, ""); }
        @Override public String getVerifiedPackage(String targetAlias) { return "meta_ai".equals(targetAlias) ? pkg : ""; }
        @Override public String getObservedForegroundPackage() { return pkg; }
    }

    @Test public void explicitRetryAuthorizesOnlyUnverifiedSceneAndPreservesLegacyArtifacts() throws Exception {
        String projectId="v1547_authorized_retry";
        List<String> prompts=Arrays.asList(SHARED_PREFIX+" first office scene",
            SHARED_PREFIX+" second interview scene", SHARED_PREFIX+" third confidence scene");
        File root=tempFolder.newFolder("legacy_retry_repo");
        ProjectRepository repo=new ProjectRepository(root);
        seedProjectWithScene1Verified(root,repo,projectId,prompts);
        repo.updateWorkflowArtifacts(projectId,art->art.put("metaAiSendAttempt",
            new JSONObject().put("sceneIndex",1).put("promptText",prompts.get(1)).put("visualRetryAttempted",true)));
        String imagesBefore=repo.loadWorkflowArtifacts(projectId).getJSONArray("generatedImages").toString();
        assertFalse(MetaAiStepAutomation.authorizeNativeRetry(repo,validImageVerifier(),projectId,1));
        assertTrue(MetaAiStepAutomation.authorizeNativeRetry(repo,validImageVerifier(),projectId,2));
        JSONObject after=repo.loadWorkflowArtifacts(projectId);
        assertEquals(imagesBefore,after.getJSONArray("generatedImages").toString());
        assertTrue(after.getJSONObject("metaAiSendAttempt").getBoolean("visualRetryAttempted"));
        assertTrue(MetaAiStepAutomation.matchesNativeRetryAuthorization(after,1,prompts.get(1)));
        assertFalse(MetaAiStepAutomation.matchesNativeRetryAuthorization(after,2,prompts.get(2)));
    }
    @Test public void authorizedHomeRetryTypesOnlyScene2WithoutHistoryScrollOrTouchingScene1() throws Exception {
        String projectId="v1549_authorized_home_retry";
        List<String> prompts=build132Prompts();
        File root=tempFolder.newFolder("authorized_home_retry");
        ProjectRepository repo=new ProjectRepository(root);
        seedProjectWithScene1Verified(root,repo,projectId,prompts);
        repo.updateWorkflowArtifacts(projectId,art->art.put("metaAiSendAttempt",
            new JSONObject().put("sceneIndex",1).put("prompt",prompts.get(1)).put("createdAtMs",1234L)));
        String imageBefore=repo.loadWorkflowArtifacts(projectId).getJSONArray("generatedImages").toString();
        assertTrue(MetaAiStepAutomation.authorizeNativeRetry(repo,validImageVerifier(),projectId,2,true));
        assertTrue(repo.loadWorkflowArtifacts(projectId).getJSONObject("metaAiNativeRetryAuthorization").getBoolean("allowEmptyHome"));
        // Production private inspection suppresses raw editable text. This fixture
        // reproduces the observed anonymous native composer with a separate placeholder.
        UiElementInfo home=new UiElementInfo("composer","android.widget.EditText","","","",
            true,true,false,true,40,1175,1040,1429);
        UiElementInfo homeHint=new UiElementInfo("","android.widget.TextView","","Ask Meta AI…","",
            false,false,false,true,76,1200,330,1280);
        UiElementInfo homeLogo=new UiElementInfo("","android.widget.ImageView","","","",
            false,false,false,true,455,585,625,755);
        StubDriver driver=new StubDriver("com.facebook.stella") {
            @Override public ActionOutcome inspectScreen(String alias) {
                return ActionOutcome.inspection("native home",pkg,Arrays.asList(home,homeHint,homeLogo));
            }
            @Override public boolean isKeyboardVisible() { return true; }
            @Override public ActionOutcome setText(String a,String b,String c,String value,String alias) {
                setTextValues.add(value);
                return ActionOutcome.error("ACTION_FAILED","test stops before real Send",pkg);
            }
            @Override public ActionOutcome scrollMetaAiToPreviousMessage(UiElementInfo reply) {
                throw new AssertionError("User-authorized retry must not scroll old history");
            }
        };
        ArtifactVerifier verifier=validImageVerifier();
        MetaAiStepAutomation auto=new MetaAiStepAutomation(repo,driver,verifier,grantedController(),
            singleFreshScanner(901L,"unused.png",new byte[]{1}),new ImageArtifactImporter(null,repo,verifier),
            40L,40L,40L,0L);
        StepOutcome result=auto.execute(projectId);
        assertEquals(result.detail,"META_AI_PROMPT_INPUT_FAILED",result.waitingReason);
        assertEquals(Collections.singletonList(prompts.get(1)),driver.setTextValues);
        assertTrue(driver.clickedLabels.isEmpty());
        assertTrue(driver.tapCoordinates.isEmpty());
        JSONObject after=repo.loadWorkflowArtifacts(projectId);
        assertEquals(imageBefore,after.getJSONArray("generatedImages").toString());
        assertEquals(1,after.getInt("metaAiNextPromptIndex"));
        assertFalse(after.has("metaAiSendAttempt"));
        assertFalse(after.has("metaAiNativeRetryAuthorization"));
    }

}
