package com.jarvis.ai;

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
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Queue;
import java.util.concurrent.atomic.AtomicInteger;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

/**
 * JARVIS V1537 regression suite for Meta AI automatic prompt submission on Android 16:
 * - Multiline composer detection and exact full-prompt verification
 * - Blue circular upward-arrow Send button detection while soft keyboard stays open
 * - Verified-bounds enforcement (no unverified or hardcoded coordinates)
 * - Accessibility ACTION_CLICK followed by single dispatchGesture (tapAt) fallback
 * - Duplicate prompt submission prevention & exact checkpoint resume from Scene 2+
 * - All 13 live dashboard diagnostic events and exact failure codes (never false success)
 * - Version bump (1537 / 1.0.1537), engine preservation (V1028), HTML sync, accessibility source contract
 */
public class MetaAiV1537AutoSendRegressionTest {

    @Rule
    public TemporaryFolder tempFolder = new TemporaryFolder();

    @Test
    public void detectsModernMetaAiBlueArrowShapesWhileKeyboardOpenAndRejectsInvalidShapes() {
        int[] metaBlues = new int[] {
            0xff0064e0, // Meta primary blue
            0xff0866ff, // Meta/Facebook bright blue
            0xff00a3ff, // Bright sky blue arrow button
            0xff0095f6, // Vibrant Meta/IG blue
            0xff2563eb  // Royal blue variant
        };
        for (int blue : metaBlues) {
            int c = blue;
            ChatGptSendIconDetector.Bounds hit = ChatGptSendIconDetector.findMeta(
                (x, y) -> drawArrowButton(x, y, 970, 1340, 44, c, true),
                1080, 2400, 760, 1080, 1080, 1520
            );
            assertNotNull("Expected blue circular up-arrow hit for #" + Integer.toHexString(c), hit);
            assertTrue(hit.left < 970 && hit.right > 970 && hit.top < 1340 && hit.bottom > 1340);

            // Plain blue circle without upward arrow must be rejected.
            assertNull(
                "Plain blue circle without arrow must be rejected for #" + Integer.toHexString(c),
                ChatGptSendIconDetector.findMeta(
                    (x, y) -> drawArrowButton(x, y, 970, 1340, 44, c, false),
                    1080, 2400, 760, 1080, 1080, 1520
                )
            );
        }
        // Outside composer zone must be rejected.
        assertNull(ChatGptSendIconDetector.findMeta(
            (x, y) -> drawArrowButton(x, y, 970, 1340, 44, 0xff0082fb, true),
            1080, 2400, 760, 200, 1080, 760
        ));
    }

    @Test
    public void verifiesExactMultilinePromptAndComposerClearanceSafely() {
        String prompt = "Warm cinematic sunrise over ancient stone library,\nsoft amber light beams 16:9";
        UiElementInfo multilineComposerWithPrompt = new UiElementInfo(
            "com.facebook.stella:id/composer", "android.widget.EditText", "",
            "Warm cinematic sunrise over ancient stone library,  \r\n  soft amber light beams 16:9",
            "Ask Meta AI", true, true, false, true, 40, 1060, 900, 1380
        );
        UiElementInfo truncatedComposer = new UiElementInfo(
            "com.facebook.stella:id/composer", "android.widget.EditText", "",
            "Warm cinematic sunrise over ancient stone library",
            "Ask Meta AI", true, true, false, true, 40, 1060, 900, 1380
        );
        UiElementInfo emptyComposer = new UiElementInfo(
            "com.facebook.stella:id/composer", "android.widget.EditText", "",
            "", "Ask Meta AI", true, true, false, true, 40, 1060, 900, 1380
        );
        UiElementInfo hintEchoComposer = new UiElementInfo(
            "com.facebook.stella:id/composer", "android.widget.EditText", "",
            "Ask Meta AI", "Ask Meta AI", true, true, false, true, 40, 1060, 900, 1380
        );

        assertTrue(UiCheckHelper.isExactMetaAiPromptInComposer(
            Collections.singletonList(multilineComposerWithPrompt), prompt
        ));
        assertFalse(UiCheckHelper.isExactMetaAiPromptInComposer(
            Collections.singletonList(truncatedComposer), prompt
        ));
        assertFalse(UiCheckHelper.isExactMetaAiPromptInComposer(
            Collections.singletonList(emptyComposer), prompt
        ));
        assertFalse(UiCheckHelper.isExactMetaAiPromptInComposer(
            Collections.singletonList(hintEchoComposer), prompt
        ));

        // Composer cleared ONLY counts when prompt is no longer inside composer and no blocking error appears.
        assertTrue(UiCheckHelper.isComposerClearedAfterVerifiedPrompt(
            Collections.singletonList(emptyComposer), prompt
        ));
        assertFalse(UiCheckHelper.isComposerClearedAfterVerifiedPrompt(
            Collections.singletonList(multilineComposerWithPrompt), prompt
        ));
        UiElementInfo networkErr = new UiElementInfo(
            "", "android.widget.TextView", "", "Something went wrong. Please try again.", "",
            false, false, false, true, 120, 600, 960, 720
        );
        assertFalse(UiCheckHelper.isComposerClearedAfterVerifiedPrompt(
            Arrays.asList(emptyComposer, networkErr), prompt
        ));
    }

    @Test
    public void findsUnlabeledSendAtMultilineFooterAndRejectsDistantChipsOrUnverifiedBounds() {
        // Tall multiline composer while keyboard is open.
        UiElementInfo composer = new UiElementInfo(
            "meta:id/composer", "android.widget.EditText", "",
            "A long detailed scene prompt spanning multiple lines in Meta AI",
            "Ask Meta AI", true, true, false, true, 40, 1020, 920, 1360
        );
        UiElementInfo expandUpperRight = new UiElementInfo(
            "", "android.widget.ImageButton", "", "", "",
            true, false, false, true, 940, 1030, 1020, 1110
        );
        UiElementInfo regenerateChip = new UiElementInfo(
            "", "android.widget.Button", "Regenerate image", "Regenerate", "",
            true, false, false, true, 930, 1300, 1040, 1380
        );
        UiElementInfo footerSendIcon = new UiElementInfo(
            "", "android.widget.ImageButton", "", "", "",
            true, false, false, true, 920, 1320, 1020, 1420
        );

        UiElementInfo found = UiCheckHelper.findEnabledSendButtonForComposer(
            Arrays.asList(composer, expandUpperRight, regenerateChip, footerSendIcon), composer
        );
        assertSame(footerSendIcon, found);
        assertTrue(UiCheckHelper.isVerifiedSendButtonBounds(footerSendIcon, composer));

        // Unverified bounds must always be rejected (never allow hardcoded coords).
        UiElementInfo emptyBounds = new UiElementInfo(
            "meta:id/send", "android.widget.ImageButton", "Send", "", "",
            true, false, false, true, 0, 0, 0, 0
        );
        UiElementInfo negativeBounds = new UiElementInfo(
            "meta:id/send", "android.widget.ImageButton", "Send", "", "",
            true, false, false, true, -10, 1300, 90, 1400
        );
        UiElementInfo oversizedBounds = new UiElementInfo(
            "meta:id/send", "android.widget.ImageButton", "Send", "", "",
            true, false, false, true, 700, 1100, 1080, 1500
        );
        UiElementInfo invertedBounds = new UiElementInfo(
            "meta:id/send", "android.widget.ImageButton", "Send", "", "",
            true, false, false, true, 1000, 1400, 900, 1300
        );
        assertFalse(UiCheckHelper.isVerifiedSendButtonBounds(emptyBounds, composer));
        assertFalse(UiCheckHelper.isVerifiedSendButtonBounds(negativeBounds, composer));
        assertFalse(UiCheckHelper.isVerifiedSendButtonBounds(oversizedBounds, composer));
        assertFalse(UiCheckHelper.isVerifiedSendButtonBounds(invertedBounds, composer));
    }

    @Test
    public void keyboardOpenClickFailureFallsBackToSingleVerifiedGestureAndEmitsAll13Events() throws Exception {
        ProjectRepository repo = seedThreeSceneProjectWithScene1Verified("proj_v1537_gesture");
        ArtifactVerifier verifier = validImageVerifier();
        ImageArtifactImporter importer = new ImageArtifactImporter(null, repo, verifier);

        String scene2Prompt = repo.loadWorkflowArtifacts("proj_v1537_gesture")
            .getJSONArray("chatgptImagePrompts").getString(1);
        String scene3Prompt = repo.loadWorkflowArtifacts("proj_v1537_gesture")
            .getJSONArray("chatgptImagePrompts").getString(2);

        UiElementInfo emptyComposer = new UiElementInfo(
            "meta:id/composer", "android.widget.EditText", "Ask Meta AI", "", "Ask Meta AI",
            true, true, false, true, 40, 1060, 900, 1360
        );
        UiElementInfo filledComposerScene2 = new UiElementInfo(
            "meta:id/composer", "android.widget.EditText", "Ask Meta AI", scene2Prompt, "Ask Meta AI",
            true, true, false, true, 40, 1060, 900, 1360, false,
            null, false, false, "", MetaAiMessageReadback.capture(scene2Prompt, null), true
        );
        UiElementInfo filledComposerScene3 = new UiElementInfo(
            "meta:id/composer", "android.widget.EditText", "Ask Meta AI", scene3Prompt, "Ask Meta AI",
            true, true, false, true, 40, 1060, 900, 1360, false,
            null, false, false, "", MetaAiMessageReadback.capture(scene3Prompt, null), true
        );
        UiElementInfo labeledSendBtn = new UiElementInfo(
            "meta:id/send", "android.widget.ImageButton", "Send", "", "",
            true, false, false, true, 920, 1280, 1020, 1380
        );
        UiElementInfo sentBubbleScene2 = new UiElementInfo(
            "meta:id/sent_msg", "android.widget.TextView", "", scene2Prompt, "",
            false, false, false, true, 180, 120, 1040, 210, false,
            null, false, false, "", MetaAiMessageReadback.capture(scene2Prompt, null), false
        );
        UiElementInfo sentBubbleScene3 = new UiElementInfo(
            "meta:id/sent_msg", "android.widget.TextView", "", scene3Prompt, "",
            false, false, false, true, 180, 120, 1040, 210, false,
            null, false, false, "", MetaAiMessageReadback.capture(scene3Prompt, null), false
        );
        UiElementInfo generatingNode = new UiElementInfo(
            "", "android.widget.TextView", "", "Generating image...", "",
            false, false, false, true, 60, 420, 720, 490
        );
        UiElementInfo readyWithDownload = new UiElementInfo(
            "meta:id/gen_img", "android.widget.ImageView", "Generated image", "", "",
            true, false, false, true, 40, 220, 1040, 1020
        );
        UiElementInfo dlBtn = new UiElementInfo(
            "meta:id/dl", "android.widget.ImageButton", "Download image", "Download", "",
            true, false, false, true, 820, 120, 920, 220
        );
        UiElementInfo viewerEdit = new UiElementInfo(
            "meta:id/edit", "android.widget.EditText", "", "", "Describe your changes...",
            true, true, false, true, 40, 1900, 1000, 2060
        );

        final int[] genPolls = new int[] { 0 };
        final int[] sendTaps = new int[] { 0 };
        final boolean[] inViewer = new boolean[] { false };
        RecordingDriver driver = new RecordingDriver("com.facebook.stella") {
            private ActionOutcome currentScreen() {
                int pasted = setTextValues.size();
                int tapped = sendTaps[0];
                if (pasted == 0) {
                    return ActionOutcome.inspection("ok", "com.facebook.stella",
                        Collections.singletonList(emptyComposer));
                }
                String activePrompt = setTextValues.get(pasted - 1);
                UiElementInfo sentBubble = activePrompt.equals(scene2Prompt)
                    ? sentBubbleScene2 : sentBubbleScene3;
                if (tapped < pasted) {
                    UiElementInfo filled = activePrompt.equals(scene2Prompt)
                        ? filledComposerScene2 : filledComposerScene3;
                    return ActionOutcome.inspection("ok", "com.facebook.stella",
                        Arrays.asList(filled, labeledSendBtn));
                }
                if (genPolls[0] < tapped * 2) {
                    genPolls[0]++;
                    return ActionOutcome.inspection("ok", "com.facebook.stella",
                        Arrays.asList(emptyComposer, sentBubble, generatingNode));
                }
                if (downloadedCount() < pasted) {
                    if (inViewer[0]) {
                        return ActionOutcome.inspection("ok", "com.facebook.stella",
                            Arrays.asList(readyWithDownload, dlBtn, viewerEdit));
                    }
                    return ActionOutcome.inspection("ok", "com.facebook.stella",
                        Arrays.asList(emptyComposer, sentBubble, readyWithDownload));
                }
                return ActionOutcome.inspection("ok", "com.facebook.stella",
                    Collections.singletonList(emptyComposer));
            }

            private int downloadedCount() {
                try {
                    return repo.loadWorkflowArtifacts("proj_v1537_gesture")
                        .optJSONArray("generatedImages").length() - 1;
                } catch (Exception e) {
                    return 0;
                }
            }

            @Override
            public ActionOutcome tapAt(float x, float y, String targetAlias) {
                if (y > 1200f && sendTaps[0] < setTextValues.size()) {
                    sendTaps[0]++;
                    keyboardVisible = false;
                    return super.tapAt(x, y, targetAlias);
                }
                if (y < 1050f && genPolls[0] >= sendTaps[0] * 2) {
                    inViewer[0] = true;
                }
                return ActionOutcome.success("tap-card", pkg);
            }

            @Override
            public ActionOutcome click(String viewId, String contentDesc, String text, String targetAlias) {
                if ("meta:id/dl".equals(viewId)) {
                    inViewer[0] = false;
                    keyboardVisible = true;
                } else if ("meta:id/gen_img".equals(viewId)) {
                    inViewer[0] = true;
                }
                return super.click(viewId, contentDesc, text, targetAlias);
            }

            @Override public ActionOutcome waitForForeground(String targetAlias, long timeoutMs) {
                return currentScreen();
            }

            @Override public ActionOutcome inspectScreen(String targetAlias) {
                return currentScreen();
            }
        };
        driver.keyboardVisible = true;
        driver.clickFailsForSend = true; // Force accessibility ACTION_CLICK failure -> gesture fallback.

        AtomicInteger mediaId = new AtomicInteger(300);
        AtomicInteger nextScene = new AtomicInteger(2);
        MediaScanner scanner = new MediaScanner() {
            @Override
            public MediaBaseline captureBaseline() {
                long sec = 2_200_000_000L + mediaId.get();
                return new MediaBaseline(sec * 1000L, Collections.singleton(101L));
            }

            @Override
            public List<DiscoveredImage> findNewImagesSince(MediaBaseline baseline, long timeoutMs) {
                int id = mediaId.incrementAndGet();
                int s = nextScene.getAndIncrement();
                byte[] bytes = ("v1537-verified-scene-" + s).getBytes(StandardCharsets.UTF_8);
                long sec = baseline.timestampSeconds + 2L;
                return Collections.singletonList(new DiscoveredImage(
                    id, null, "scene_" + s + ".png", "image/png", bytes.length,
                    sec, sec, sec * 1000L, false, () -> new ByteArrayInputStream(bytes)
                ));
            }
        };

        List<String> eventTraceSnapshots = new ArrayList<>();
        MetaAiStepAutomation auto = new MetaAiStepAutomation(
            repo, driver, verifier, grantedController(), scanner, importer, 40L, 40L, 40L, 0L
        );
        StepOutcome outcome = null;
        for (int i = 0; i < 6; i++) {
            outcome = auto.execute("proj_v1537_gesture", 0, d -> {
                if (d != null && d.diagnosticEventLog != null && !d.diagnosticEventLog.isEmpty()) {
                    eventTraceSnapshots.add(d.diagnosticEventLog);
                }
            });
            if (outcome.type != StepOutcome.Type.CONTINUE) {
                break;
            }
        }

        assertEquals("Expected COMPLETED after resuming Scene 2 and Scene 3 (got "
                + outcome.type + ": " + outcome.waitingReason + " / " + outcome.detail + ")",
            StepOutcome.Type.COMPLETED, outcome.type);
        // Never dismiss keyboard or press Back before attempting Send.
        assertEquals(0, driver.dismissKeyboardCount);
        assertEquals(0, driver.goBackCount);
        // Both Scene 2 and Scene 3 must have used verified tapAt center (970, 1330), NEVER hardcoded coords.
        assertEquals(2, driver.tapCoordinates.size());
        for (float[] pt : driver.tapCoordinates) {
            assertEquals(970f, pt[0], 1f);
            assertEquals(1330f, pt[1], 1f);
        }
        // Only Scene 2 & Scene 3 prompts were pasted (Scene 1 was preserved from checkpoint).
        assertEquals(Arrays.asList(scene2Prompt, scene3Prompt), driver.setTextValues);
        assertEquals(3, repo.loadWorkflowArtifacts("proj_v1537_gesture").getJSONArray("generatedImages").length());

        String allTraces = String.join("\n", eventTraceSnapshots);
        String[] requiredEvents = new String[] {
            MetaAiStepAutomation.EVENT_META_AI_FOREGROUND_VERIFIED,
            MetaAiStepAutomation.EVENT_COMPOSER_FOUND,
            MetaAiStepAutomation.EVENT_EXACT_PROMPT_VERIFIED,
            MetaAiStepAutomation.EVENT_KEYBOARD_OPEN_DETECTED,
            MetaAiStepAutomation.EVENT_BLUE_SEND_BUTTON_FOUND,
            MetaAiStepAutomation.EVENT_SEND_BOUNDS_VERIFIED,
            MetaAiStepAutomation.EVENT_SEND_CLICK_ATTEMPTED,
            MetaAiStepAutomation.EVENT_SEND_GESTURE_COMPLETED,
            MetaAiStepAutomation.EVENT_SEND_SUBMISSION_VERIFIED,
            MetaAiStepAutomation.EVENT_IMAGE_GENERATING,
            MetaAiStepAutomation.EVENT_IMAGE_DOWNLOADED,
            MetaAiStepAutomation.EVENT_IMAGE_VERIFIED,
            MetaAiStepAutomation.EVENT_NEXT_SCENE_STARTED
        };
        for (String ev : requiredEvents) {
            assertTrue("Missing live diagnostic event " + ev + " in: " + allTraces,
                allTraces.contains(ev));
        }
    }

    @Test
    public void preventsDuplicateSendWhenClickAlreadySubmittedPromptDespiteErrorReturn() throws Exception {
        ProjectRepository repo = seedThreeSceneProjectWithScene1Verified("proj_v1537_dedup");
        ArtifactVerifier verifier = validImageVerifier();
        ImageArtifactImporter importer = new ImageArtifactImporter(null, repo, verifier);
        String scene2Prompt = repo.loadWorkflowArtifacts("proj_v1537_dedup")
            .getJSONArray("chatgptImagePrompts").getString(1);

        UiElementInfo emptyComposer = new UiElementInfo(
            "meta:id/composer", "android.widget.EditText", "Ask Meta AI", "", "Ask Meta AI",
            true, true, false, true, 40, 1060, 900, 1360
        );
        UiElementInfo filledComposer = new UiElementInfo(
            "meta:id/composer", "android.widget.EditText", "Ask Meta AI", scene2Prompt, "Ask Meta AI",
            true, true, false, true, 40, 1060, 900, 1360, false,
            null, false, false, "", MetaAiMessageReadback.capture(scene2Prompt, null), true
        );
        UiElementInfo sendBtn = new UiElementInfo(
            "meta:id/send", "android.widget.ImageButton", "Send message", "", "",
            true, false, false, true, 920, 1280, 1020, 1380
        );
        UiElementInfo outgoingBubble = new UiElementInfo(
            "", "android.widget.TextView", "", scene2Prompt, "",
            false, false, false, true, 120, 400, 1000, 620
        );
        UiElementInfo generating = new UiElementInfo(
            "", "android.widget.TextView", "", "Generating image...", "",
            false, false, false, true, 80, 660, 700, 720
        );

        RecordingDriver driver = new RecordingDriver("com.facebook.stella");
        driver.keyboardVisible = true;
        driver.clickFailsForSend = true; // Returns failure, BUT prompt actually submitted!
        driver.waitForegroundResult = ActionOutcome.inspection("ok", "com.facebook.stella",
            Collections.singletonList(emptyComposer));
        driver.inspectQueue.add(ActionOutcome.inspection("ok", "com.facebook.stella",
            Arrays.asList(filledComposer, sendBtn)));
        // Post-ACTION_CLICK screen shows composer cleared + outgoing bubble + generating.
        driver.inspectQueue.add(ActionOutcome.inspection("ok", "com.facebook.stella",
            Arrays.asList(emptyComposer, outgoingBubble, generating)));

        // Stop after generation wait fails so test isolates duplicate-send prevention cleanly.
        MediaScanner emptyScanner = new MediaScanner() {
            @Override
            public MediaBaseline captureBaseline() {
                return new MediaBaseline(2_200_000_000_000L, Collections.emptySet());
            }

            @Override
            public List<DiscoveredImage> findNewImagesSince(MediaBaseline baseline, long timeoutMs) {
                return Collections.emptyList();
            }
        };

        MetaAiStepAutomation auto = new MetaAiStepAutomation(
            repo, driver, verifier, grantedController(), emptyScanner, importer, 40L, 60L, 40L, 0L
        );
        auto.execute("proj_v1537_dedup", 0, null);

        assertEquals("Send click must be attempted at most once", 1, driver.sendClickAttempts);
        assertEquals("Must NOT dispatch duplicate gesture tap when submission is already confirmed",
            0, driver.tapCoordinates.size());
    }

    @Test
    public void reportsExplicitFailureWhenPromptRemainsStuckInsteadOfFalseSuccess() throws Exception {
        ProjectRepository repo = seedThreeSceneProjectWithScene1Verified("proj_v1537_stuck");
        ArtifactVerifier verifier = validImageVerifier();
        ImageArtifactImporter importer = new ImageArtifactImporter(null, repo, verifier);
        String scene2Prompt = repo.loadWorkflowArtifacts("proj_v1537_stuck")
            .getJSONArray("chatgptImagePrompts").getString(1);

        UiElementInfo emptyComposer = new UiElementInfo(
            "meta:id/composer", "android.widget.EditText", "Ask Meta AI", "", "Ask Meta AI",
            true, true, false, true, 40, 1060, 900, 1360
        );
        UiElementInfo filledComposer = new UiElementInfo(
            "meta:id/composer", "android.widget.EditText", "Ask Meta AI", scene2Prompt, "Ask Meta AI",
            true, true, false, true, 40, 1060, 900, 1360, false,
            null, false, false, "", MetaAiMessageReadback.capture(scene2Prompt, null), true
        );
        UiElementInfo sendBtn = new UiElementInfo(
            "meta:id/send", "android.widget.ImageButton", "Send", "", "",
            true, false, false, true, 920, 1280, 1020, 1380
        );

        RecordingDriver driver = new RecordingDriver("com.facebook.stella");
        driver.keyboardVisible = true;
        driver.clickFailsForSend = true;
        driver.waitForegroundResult = ActionOutcome.inspection("ok", "com.facebook.stella",
            Collections.singletonList(emptyComposer));
        // Always returns stuck filled composer + Send button.
        driver.defaultInspectResult = ActionOutcome.inspection("ok", "com.facebook.stella",
            Arrays.asList(filledComposer, sendBtn));

        MediaScanner emptyScanner = new MediaScanner() {
            @Override
            public MediaBaseline captureBaseline() {
                return new MediaBaseline(2_200_000_000_000L, Collections.emptySet());
            }

            @Override
            public List<DiscoveredImage> findNewImagesSince(MediaBaseline baseline, long timeoutMs) {
                return Collections.emptyList();
            }
        };

        MetaAiStepAutomation auto = new MetaAiStepAutomation(
            repo, driver, verifier, grantedController(), emptyScanner, importer, 40L, 60L, 40L, 0L
        );
        StepOutcome outcome = auto.execute("proj_v1537_stuck", 0, null);

        assertEquals(StepOutcome.Type.WAITING_USER, outcome.type);
        assertTrue("Expected honest send failure reason, got: " + outcome.waitingReason + " / " + outcome.detail,
            (outcome.waitingReason + " " + outcome.detail).toUpperCase().contains("SEND"));
        assertEquals("Must attempt at most one gesture fallback per prompt", 1, driver.tapCoordinates.size());
        // Scene 1 verified image must still be preserved untouched.
        assertEquals(1, repo.loadWorkflowArtifacts("proj_v1537_stuck").getJSONArray("generatedImages").length());
    }

    @Test
    public void versionConstantsDashboardSyncAndAccessibilitySourceContractMatchV1537() throws Exception {
        assertTrue(JarvisVersionInfo.DEFAULT_PACKAGE_VERSION_CODE >= 1537);
        assertTrue(JarvisVersionInfo.DEFAULT_PACKAGE_VERSION_NAME.startsWith("1.0."));
        assertEquals("V1028", JarvisVersionInfo.ENGINE_VERSION);
        assertEquals(1028, JarvisVersionInfo.ENGINE_CODE);

        LiveDiagnostics d = new LiveDiagnostics();
        MetaAiStepAutomation.appendDiagnosticEvent(d, MetaAiStepAutomation.EVENT_META_AI_FOREGROUND_VERIFIED);
        MetaAiStepAutomation.appendDiagnosticEvent(d, MetaAiStepAutomation.EVENT_META_AI_FOREGROUND_VERIFIED);
        MetaAiStepAutomation.appendDiagnosticEvent(d, MetaAiStepAutomation.EVENT_KEYBOARD_OPEN_DETECTED);
        LiveDiagnostics restored = LiveDiagnostics.fromJson(d.toJson());
        assertEquals(
            "META_AI_FOREGROUND_VERIFIED -> KEYBOARD_OPEN_DETECTED",
            restored.diagnosticEventLog
        );

        File root = resolveProjectRoot();
        String rootHtml = read(new File(root, "index.html"));
        String assetHtml = read(new File(root, "app/src/main/assets/index.html"));
        assertEquals("index.html and assets copy must remain byte-identical", rootHtml, assetHtml);
        assertTrue(assetHtml.contains("Meta AI Event Trace:"));

        String svcSrc = read(new File(root, "app/src/main/java/com/jarvis/ai/JarvisAccessibilityService.java"));
        assertTrue(svcSrc.contains("performFindMetaAiVisualSend") || svcSrc.contains("inspectMetaAiAutomationElements("));
        assertTrue(svcSrc.contains("includeNativeMetaAiReadback") || svcSrc.contains("boolean includeMetaAiDraftText"));
        assertTrue(svcSrc.contains("\"meta_ai\".equalsIgnoreCase(requestedTarget)"));

        String driverSrc = read(new File(root, "app/src/main/java/com/jarvis/ai/AccessibilityAutomationDriver.java"));
        assertTrue(driverSrc.contains("inspectMetaAiAutomationElements(") || driverSrc.contains("inspectVisibleElements"));
    }

    private ProjectRepository seedThreeSceneProjectWithScene1Verified(String projectId) throws Exception {
        ProjectRepository repo = new ProjectRepository(tempFolder.getRoot());
        repo.saveProject(projectId, "V1537 Test", "S1\n\nS2\n\nS3", "voice.mp3", "audio/mpeg",
            "voice-bytes".getBytes(StandardCharsets.UTF_8));
        repo.updateWorkflowArtifacts(projectId, art -> {
            art.put("sceneSegments", new JSONArray().put("S1").put("S2").put("S3"));
            art.put("chatgptImagePrompts", new JSONArray()
                .put("Scene 1 sunrise over mountain valley 16:9")
                .put("Scene 2 misty emerald forest path with warm sunbeams 16:9")
                .put("Scene 3 glowing lantern beside tranquil lotus pond 16:9"));
            art.put("chatgptImagePromptsVerified", true);
            art.put("chatgptAnimationPrompts", new JSONArray()
                .put("Zoom in").put("Pan right").put("Slow tilt"));
            art.put("chatgptAnimationPromptsVerified", true);
        });
        ImageArtifactImporter importer = new ImageArtifactImporter(null, repo, validImageVerifier());
        byte[] s1 = "verified-scene-1-bytes".getBytes(StandardCharsets.UTF_8);
        importer.importAndVerifyImages(projectId, Collections.singletonList(
            new ImageArtifactImporter.ImageImportCandidate(
                null, "scene_1.png", ImageArtifactImporter.SOURCE_MEDIASTORE_AUTOSAVE,
                101L, 1_700_000_001L, () -> new ByteArrayInputStream(s1)
            )
        ));
        repo.updateWorkflowArtifacts(projectId, art -> art.put("metaAiNextPromptIndex", 1));
        return repo;
    }

    private static int drawArrowButton(int x, int y, int cx, int cy, int r, int blueColor, boolean arrow) {
        int dx = x - cx;
        int dy = y - cy;
        if (dx * dx + dy * dy > r * r) {
            return 0xffffffff;
        }
        if (arrow && ((Math.abs(dx) <= 2 && dy >= -18 && dy <= 18)
            || (Math.abs(dx) <= 18 && Math.abs(dy - (Math.abs(dx) - 18)) <= 3))) {
            return 0xffffffff;
        }
        return blueColor;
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
            @Override
            public PermissionStatus checkStatus() {
                return PermissionStatus.FULL_GRANTED;
            }

            @Override
            public boolean requestPermission() {
                return true;
            }
        };
    }

    private static File resolveProjectRoot() {
        File cwd = new File("").getAbsoluteFile();
        if (new File(cwd, "index.html").isFile()) return cwd;
        File parent = cwd.getParentFile();
        if (parent != null && new File(parent, "index.html").isFile()) return parent;
        return cwd;
    }

    private static String read(File f) throws Exception {
        return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
    }

    private static class RecordingDriver implements AutomationDriver {
        final String pkg;
        final List<String> setTextValues = new ArrayList<>();
        final List<float[]> tapCoordinates = new ArrayList<>();
        final Queue<ActionOutcome> inspectQueue = new ArrayDeque<>();
        ActionOutcome waitForegroundResult = ActionOutcome.error("TIMEOUT", "timeout", "");
        ActionOutcome defaultInspectResult = null;
        boolean keyboardVisible = false;
        boolean clickFailsForSend = false;
        int sendClickAttempts = 0;
        int dismissKeyboardCount = 0;
        int goBackCount = 0;

        RecordingDriver(String pkg) {
            this.pkg = pkg;
        }

        @Override public boolean isAccessibilityRegistered() { return true; }
        @Override public boolean isAccessibilityConnected() { return true; }
        @Override public boolean supportsAdaptiveUiActions() { return true; }
        @Override public boolean launchApp(String targetAlias) { return true; }
        @Override public boolean launchUrl(String url, String targetAlias) { return true; }
        @Override public boolean isKeyboardVisible() { return keyboardVisible; }

        @Override
        public ActionOutcome dismissTargetKeyboard(String targetAlias) {
            dismissKeyboardCount++;
            return ActionOutcome.success("dismissed", pkg);
        }

        @Override
        public ActionOutcome waitForForeground(String targetAlias, long timeoutMs) {
            return waitForegroundResult;
        }

        @Override
        public ActionOutcome inspectScreen(String targetAlias) {
            if (!inspectQueue.isEmpty()) return inspectQueue.poll();
            if (defaultInspectResult != null) return defaultInspectResult;
            return waitForegroundResult;
        }

        @Override
        public ActionOutcome setText(String viewId, String contentDesc, String text, String inputText, String targetAlias) {
            setTextValues.add(inputText);
            return ActionOutcome.success("ok", pkg);
        }

        @Override
        public ActionOutcome click(String viewId, String contentDesc, String text, String targetAlias) {
            String label = (contentDesc + " " + text + " " + viewId).toLowerCase();
            boolean looksSend = label.contains("send") || (contentDesc.isEmpty() && text.isEmpty() && viewId.isEmpty());
            if (looksSend) {
                sendClickAttempts++;
                if (clickFailsForSend) {
                    return ActionOutcome.error("ACTION_CLICK_FAILED", "click returned false", pkg);
                }
            }
            return ActionOutcome.success("ok", pkg);
        }

        @Override public ActionOutcome scroll(String direction, String targetAlias) { return ActionOutcome.success("ok", pkg); }
        @Override public ActionOutcome swipe(String direction, String targetAlias) { return ActionOutcome.success("ok", pkg); }

        @Override
        public ActionOutcome goBack(String targetAlias) {
            goBackCount++;
            return ActionOutcome.success("back", pkg);
        }

        @Override
        public ActionOutcome tapAt(float x, float y, String targetAlias) {
            tapCoordinates.add(new float[] { x, y });
            return ActionOutcome.success("tap", pkg);
        }

        @Override public ActionOutcome captureVisibleResponse(String targetAlias) { return ActionOutcome.capture("ok", pkg, ""); }
        @Override public String getVerifiedPackage(String targetAlias) { return "meta_ai".equals(targetAlias) ? pkg : ""; }
        @Override public String getObservedForegroundPackage() { return pkg; }
    }
}
