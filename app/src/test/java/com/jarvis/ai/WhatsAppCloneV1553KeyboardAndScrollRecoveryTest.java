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
 * JARVIS V1553 regression tests for the confirmed Moto G96 5G (Android 16) Scene 58/59
 * keyboard-obstruction, scroll-to-bottom button, long collapsed prompt, and
 * CHAT_LEFT_FOREGROUND / RETURN_CHAT_NOT_VERIFIED recovery issues.
 */
public class WhatsAppCloneV1553KeyboardAndScrollRecoveryTest {

    private static final String VALID_SHA_58 =
        "5858585858585858585858585858585858585858585858585858585858585858";
    private static final String SCENE_58_PROMPT =
        "A cinematic ultra-detailed wide shot of a tranquil Himalayan cliffside sanctuary bathed in crisp silver moonlight with glowing stone lanterns and swirling valley clouds.";
    private static final String SCENE_59_PROMPT =
        "A photorealistic dramatic wide shot of an ancient copper observatory chamber inside a mountain citadel illuminated by amber oil lamps, intricate brass celestial rings, and deep indigo night sky.";
    private static final String SCENE_60_PROMPT =
        "A majestic cinematic wide shot of a misty golden river gorge spanned by a carved granite suspension bridge at sunrise with flocks of white birds rising through sunlit canyon fog.";

    private static File resolveProjectFile(String relativeFromRoot, String relativeFromApp) {
        File f = new File(relativeFromApp);
        if (f.exists()) return f;
        f = new File(relativeFromRoot);
        if (f.exists()) return f;
        return new File("../" + relativeFromRoot);
    }

    private static JSONObject buildProjectWith58VerifiedAndScene59Pending() throws Exception {
        JSONObject artifacts = new JSONObject();
        JSONArray images = new JSONArray();
        for (int i = 1; i <= 58; i++) {
            JSONObject img = new JSONObject();
            img.put("sceneNumber", i);
            img.put("filePath", "/storage/emulated/0/JARVIS/images/scene_" + i + ".jpg");
            img.put("sha256", VALID_SHA_58);
            images.put(img);
        }
        JSONArray imagePrompts = new JSONArray();
        JSONArray animationPrompts = new JSONArray();
        for (int i = 1; i <= 132; i++) {
            if (i == 58) imagePrompts.put(SCENE_58_PROMPT);
            else if (i == 59) imagePrompts.put(SCENE_59_PROMPT);
            else if (i == 60) imagePrompts.put(SCENE_60_PROMPT);
            else imagePrompts.put("Scene " + i + " cinematic landscape prompt with unique framing and lighting.");
            animationPrompts.put("Scene " + i + " slow cinematic dolly pan with subtle parallax.");
        }
        artifacts.put("generatedImages", images);
        artifacts.put("imagePrompts", imagePrompts);
        artifacts.put("animationPrompts", animationPrompts);
        artifacts.put("currentScene", 59);
        artifacts.put(WhatsAppCloneImageRecovery.KEY_SCENE_CHECKPOINT, MetaAiStepAutomation.CHECKPOINT_IMAGE_GENERATING);
        artifacts.put(WhatsAppCloneImageRecovery.KEY_SUBMITTED_SCENE, 59);
        return artifacts;
    }

    @Test
    public void safeKeyboardDismissalIsStrictlySeparatedFromViewerBackAndChatExit() {
        assertEquals(2, WhatsAppCloneImageRecovery.MAX_KEYBOARD_DISMISS_ATTEMPTS);

        // Dismiss keyboard when prompt is submitted, IME is open, viewer is closed, and genuine Meta AI chat is active.
        assertTrue(WhatsAppCloneImageRecovery.shouldDismissKeyboardSafely(true, true, false, true, 0, 2));
        assertTrue(WhatsAppCloneImageRecovery.shouldDismissKeyboardSafely(true, true, false, true, 1, 2));

        // Refuse once max attempts exhausted.
        assertFalse(WhatsAppCloneImageRecovery.shouldDismissKeyboardSafely(true, true, false, true, 2, 2));

        // Refuse if keyboard is NOT open (prevents accidental exit from Meta AI chat!).
        assertFalse(WhatsAppCloneImageRecovery.shouldDismissKeyboardSafely(true, false, false, true, 0, 2));

        // Refuse while fullscreen image viewer is open (never confuse keyboard Back with viewer Back!).
        assertFalse(WhatsAppCloneImageRecovery.shouldDismissKeyboardSafely(true, true, true, true, 0, 2));

        // Refuse if genuine Meta AI chat is not verified foreground.
        assertFalse(WhatsAppCloneImageRecovery.shouldDismissKeyboardSafely(true, true, false, false, 0, 2));

        // Refuse before submission is verified (keeps keyboard open during fill/Send!).
        assertFalse(WhatsAppCloneImageRecovery.shouldDismissKeyboardSafely(false, true, false, true, 0, 2));
    }

    @Test
    public void motoG96NavigationChevronIsDistinguishedFromNormalBack() {
        int w = 1080, h = 2400, stripTop = 2280;
        int[] pixels = new int[w * (h - stripTop)];
        int bg = 0xffe8efed, ink = 0xff8c8e8e;
        java.util.Arrays.fill(pixels, bg);
        // Video evidence: down arrow centered near (785,2335), 38px wide and 25px tall.
        for (int dx = -17; dx <= 17; dx++) {
            int y = 2325 + Math.round((17 - Math.abs(dx)) * 1.0f);
            for (int dy = -2; dy <= 2; dy++) for (int x = -2; x <= 2; x++) {
                pixels[(y + dy - stripTop) * w + 785 + dx + x] = ink;
            }
        }
        int[] hit = WhatsAppCloneKeyboardChevron.find(pixels, w, h, stripTop);
        assertTrue(hit != null);
        assertTrue(Math.abs(hit[0] - 785) <= 2);
        assertTrue(Math.abs(hit[1] - 2335) <= 3);

        // Closed IME: normal Android Back points left, not down. Never tap it.
        java.util.Arrays.fill(pixels, bg);
        for (int dy = -17; dy <= 17; dy++) {
            int x = 771 + Math.abs(dy);
            for (int dx = -2; dx <= 2; dx++) {
                pixels[(2340 + dy - stripTop) * w + x + dx] = ink;
            }
        }
        assertTrue(WhatsAppCloneKeyboardChevron.find(pixels, w, h, stripTop) == null);
        java.util.Arrays.fill(pixels, bg);
        assertTrue(WhatsAppCloneKeyboardChevron.find(pixels, w, h, stripTop) == null);
    }

    @Test
    public void keyboardDismissalUsesLiveComposerAndOnlyGuardedImeActionNotViewerHeuristic() throws Exception {
        File svc = resolveProjectFile(
            "app/src/main/java/com/jarvis/ai/JarvisAccessibilityService.java",
            "src/main/java/com/jarvis/ai/JarvisAccessibilityService.java");
        String src = new String(Files.readAllBytes(svc.toPath()), StandardCharsets.UTF_8);
        int begin = src.indexOf("String dismissCloneSoftKeyboardSafely(");
        int end = src.indexOf("boolean tapCloneScrollToBottomButton(", begin);
        assertTrue(begin >= 0 && end > begin);
        String keyboard = src.substring(begin, end);
        assertTrue(keyboard.contains("isCloneKeyboardComposerLifted(composer)"));
        assertTrue(keyboard.contains("captureCloneKeyboardChevron(expectedChatWindowId)"));
        assertFalse(keyboard.contains("GLOBAL_ACTION_BACK")); // The dismiss method must use the gated helper only.
        assertTrue(keyboard.contains("performVerifiedImeHideSystemAction("));
        assertTrue(keyboard.contains("nav.performAction(AccessibilityNodeInfo.ACTION_CLICK)"));
        assertTrue(keyboard.contains("MARKED_NAV_ARROW_GESTURE"));
        assertFalse(keyboard.contains("visibleWhatsAppViewerCandidateWindow"));
        int sysBegin = src.indexOf("private boolean performVerifiedImeHideSystemAction(");
        int sysEnd = src.indexOf("String dismissCloneSoftKeyboardSafely(", sysBegin);
        assertTrue(sysBegin >= 0 && sysEnd > sysBegin);
        String systemAction = src.substring(sysBegin, sysEnd);
        assertTrue(systemAction.contains("if (!cloneKeyboardActionAllowed("));
        assertTrue(systemAction.contains("performGlobalAction(GLOBAL_ACTION_BACK)"));
        File assist = resolveProjectFile(
            "app/src/main/java/com/jarvis/ai/WhatsAppCloneSceneAssist.java",
            "src/main/java/com/jarvis/ai/WhatsAppCloneSceneAssist.java");
        String stage = new String(Files.readAllBytes(assist.toPath()), StandardCharsets.UTF_8);
        assertTrue(stage.contains("dismissCloneSoftKeyboardSafely(c.window, projectId, scene, c.composer, keyboardDismissAttempts)"));
        assertTrue(stage.contains("keyboardLifted && keyboardDismissAttempts >="));
    }

    @Test
    public void markedMotoNavigationButtonRequiresSystemUiAndCorrectBottomBounds() {
        int[] arrow = {785, 2335, 1080, 2400};
        assertTrue(WhatsAppCloneKeyboardChevron.isKeyboardHideNavigationControl(
            "com.android.systemui", "com.android.systemui:id/back", "Back",
            660, 2280, 900, 2400, 1080, 2400, arrow));
        assertFalse(WhatsAppCloneKeyboardChevron.isKeyboardHideNavigationControl(
            "com.whatsapp", "com.whatsapp:id/back", "Back",
            660, 2280, 900, 2400, 1080, 2400, arrow));
        assertFalse(WhatsAppCloneKeyboardChevron.isKeyboardHideNavigationControl(
            "com.android.systemui", "com.android.systemui:id/back", "Back",
            0, 100, 120, 230, 1080, 2400, arrow));
        assertFalse(WhatsAppCloneKeyboardChevron.isKeyboardHideNavigationControl(
            "com.android.systemui", "com.android.systemui:id/home", "Home",
            420, 2280, 660, 2400, 1080, 2400, arrow));
        assertFalse(WhatsAppCloneKeyboardChevron.isKeyboardHideNavigationControl(
            "com.android.systemui", "com.android.systemui:id/ime_switcher", "Switch keyboard",
            920, 2280, 1080, 2400, 1080, 2400, arrow));
    }

    @Test
    public void everySceneArmsKeyboardHideFromItsOwnSendWithoutUsingImageAnchorAsAGate() {
        for (int scene = 1; scene <= 132; scene++) {
            WhatsAppCloneKeyboardChevron.PostSendTrigger trigger =
                new WhatsAppCloneKeyboardChevron.PostSendTrigger();
            // The previous scene's Send cannot arm this scene.
            assertFalse(trigger.wasDispatchAccepted());
            assertFalse(trigger.ready(false, true, true));
            trigger.onSendDispatchAccepted();
            assertTrue(trigger.wasDispatchAccepted());
            // An accepted tap alone is not enough while the draft is still in the box.
            assertFalse(trigger.ready(false, false, true));
            assertFalse(trigger.ready(false, true, false));
            // Current scene Send cleared Message; history/card matcher is still pending.
            assertTrue(trigger.ready(false, true, true));
            // Already-confirmed outgoing (Resume / manual send) retains the old route.
            assertTrue(trigger.ready(true, false, true));
        }
    }

    @Test
    public void bothSendMethodsArmPerSceneKeyboardGateBeforeImageSearch() throws Exception {
        File f = resolveProjectFile("app/src/main/java/com/jarvis/ai/WhatsAppCloneSceneAssist.java",
            "src/main/java/com/jarvis/ai/WhatsAppCloneSceneAssist.java");
        String src = new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
        int execute = src.indexOf("private static void execute(");
        int stage3 = src.indexOf("// Stage 3 (V1548-V1553)", execute);
        int search = src.indexOf("recordStage(WhatsAppCloneImageRecovery.EVENT_IMAGE_CARD_SEARCH_STARTED", stage3);
        assertTrue(execute >= 0 && stage3 > execute && search > stage3);
        String send = src.substring(execute, stage3);
        assertTrue(send.contains("new WhatsAppCloneKeyboardChevron.PostSendTrigger()"));
        assertTrue(send.contains("if (nodeClicked) keyboardAfterSend.onSendDispatchAccepted();"));
        assertTrue(send.contains("if (\"GESTURE_COMPLETED\".equals(gestureStatus))"));
        assertEquals(2, send.split("keyboardAfterSend.onSendDispatchAccepted\\(", -1).length - 1);
        String keyboard = src.substring(stage3, search);
        assertTrue(keyboard.contains("boolean postSendKeyboardReady = keyboardAfterSend.ready("));
        assertTrue(keyboard.contains("c.postSendComposerCleared()"));
        assertTrue(keyboard.contains("if (postSendKeyboardReady && !c.ambiguous)"));
        assertTrue(keyboard.contains("postSendKeyboardReady, keyboardNeedsDismiss, false, true,"));
        // An accepted Send + empty composer hides keyboard but is NOT sufficient for image recovery.
        assertTrue(keyboard.contains("if (!outgoing && c.count > 0 && !c.ambiguous)"));
        assertTrue(keyboard.contains("if (outgoing && !c.ambiguous && postSendKeyboardReady)"));
        assertTrue(src.contains("&& service.isCloneReturnChatVerified()) {"));
    }

    @Test
    public void postSendKeyboardRequiresStableReturnedComposerAndAllowsReopen() {
        WhatsAppCloneKeyboardChevron.ComposerPosition open =
            WhatsAppCloneKeyboardChevron.composerPosition(140, 1342, 699, 1462, 1080, 2400);
        WhatsAppCloneKeyboardChevron.ComposerPosition closed =
            WhatsAppCloneKeyboardChevron.composerPosition(140, 2147, 699, 2267, 1080, 2400);
        WhatsAppCloneKeyboardChevron.ComposerPosition unknown =
            WhatsAppCloneKeyboardChevron.composerPosition(0, 0, 0, 0, 1080, 2400);
        assertEquals(WhatsAppCloneKeyboardChevron.ComposerPosition.LIFTED, open);
        assertEquals(WhatsAppCloneKeyboardChevron.ComposerPosition.RETURNED, closed);
        assertEquals(WhatsAppCloneKeyboardChevron.ComposerPosition.UNKNOWN, unknown);
        assertEquals(0, WhatsAppCloneKeyboardChevron.nextClosedObservation(0, unknown, false));
        assertEquals(0, WhatsAppCloneKeyboardChevron.nextClosedObservation(1, open, false));
        assertEquals(0, WhatsAppCloneKeyboardChevron.nextClosedObservation(1, closed, true));
        int first = WhatsAppCloneKeyboardChevron.nextClosedObservation(0, closed, false);
        assertEquals(1, first);
        assertEquals(2, WhatsAppCloneKeyboardChevron.nextClosedObservation(first, closed, false));
        // Real sequence: keyboard closes, immediately reappears, then closes again.
        assertEquals(0, WhatsAppCloneKeyboardChevron.nextClosedObservation(2, open, true));
        assertEquals(1, WhatsAppCloneKeyboardChevron.nextClosedObservation(0, closed, false));
    }

    @Test
    public void postSendKeyboardRetriesTransientProofAndNeverUsesStaleSnapshotForImageSearch() throws Exception {
        File f = resolveProjectFile("app/src/main/java/com/jarvis/ai/WhatsAppCloneSceneAssist.java",
            "src/main/java/com/jarvis/ai/WhatsAppCloneSceneAssist.java");
        String src = new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
        int start = src.indexOf("// Stage 3 (V1548-V1553)");
        int search = src.indexOf("recordStage(WhatsAppCloneImageRecovery.EVENT_IMAGE_CARD_SEARCH_STARTED", start);
        assertTrue(start >= 0 && search > start);
        String gate = src.substring(start, search);
        assertTrue(gate.contains("if (!keyboardLifted && !keyboardReturned)"));
        assertTrue(gate.contains("if (closedKeyboardObservations < 2)"));
        assertTrue(gate.contains("keyboardDismissAttempts--"));
        assertTrue(gate.contains("if (\"DISMISSED\".equals(kbRes))"));
        assertTrue(gate.contains("keyboardDismissAttempts = 0;"));
        int notOpen = gate.indexOf("else if (\"NOT_OPEN\".equals(kbRes))");
        assertTrue(notOpen >= 0);
        assertTrue(gate.substring(notOpen, gate.indexOf("else if", notOpen + 8)).contains("continue;"));
    }

    @Test
    public void systemKeyboardActionRequiresLiveComposerAndConfirmedKeyboardProof() {
        // Real attached screenshot: Message box just above Gboard, display 1080x2400.
        assertTrue(WhatsAppCloneKeyboardChevron.isLiftedComposer(140, 1342, 699, 1462, 1080, 2400));
        assertTrue(WhatsAppCloneKeyboardChevron.imeAlignedWithComposer(1462, 1475, 2400));
        assertFalse(WhatsAppCloneKeyboardChevron.isLiftedComposer(140, 2147, 699, 2267, 1080, 2400));
        assertFalse(WhatsAppCloneKeyboardChevron.imeAlignedWithComposer(2267, 1475, 2400));
        assertFalse(WhatsAppCloneKeyboardChevron.imeAlignedWithComposer(1462, Integer.MAX_VALUE, 2400));
        assertTrue(WhatsAppCloneKeyboardChevron.canInvokeImeHideAction(true, true, false, true));
        assertTrue(WhatsAppCloneKeyboardChevron.canInvokeImeHideAction(true, true, true, false));
        assertFalse(WhatsAppCloneKeyboardChevron.canInvokeImeHideAction(true, true, false, false));
        assertFalse(WhatsAppCloneKeyboardChevron.canInvokeImeHideAction(true, false, true, true));
        assertFalse(WhatsAppCloneKeyboardChevron.canInvokeImeHideAction(false, true, true, true));
    }

    @Test
    public void scrollToBottomButtonDetectorMatchesWhatsAppFabAndRejectsOtherControls() {
        // Real Moto G96 5G 1080x2400 double-down FAB right above composer/IME.
        WhatsAppCloneImageRecovery.CardNode fabId = new WhatsAppCloneImageRecovery.CardNode(
            0, "android.widget.ImageButton", "com.whatsapp:id/scroll_bottom", "", "",
            true, true, true, false, false,
            936, 1110, 1044, 1218, 0
        );
        assertTrue(WhatsAppCloneImageRecovery.isScrollToBottomButtonNode(fabId, 0, 0, 1080, 2400, 1280));

        WhatsAppCloneImageRecovery.CardNode fabDesc = new WhatsAppCloneImageRecovery.CardNode(
            1, "android.widget.ImageView", "", "Scroll to bottom", "",
            true, true, true, false, false,
            930, 1980, 1038, 2088, 1
        );
        assertTrue(WhatsAppCloneImageRecovery.isScrollToBottomButtonNode(fabDesc, 0, 0, 1080, 2400, 2140));

        WhatsAppCloneImageRecovery.CardNode fabHindi = new WhatsAppCloneImageRecovery.CardNode(
            2, "android.widget.ImageButton", "", "सबसे नीचे जाएं", "",
            true, true, true, false, false,
            930, 1980, 1038, 2088, 2
        );
        assertTrue(WhatsAppCloneImageRecovery.isScrollToBottomButtonNode(fabHindi, 0, 0, 1080, 2400, 2140));

        // Reject Send, Mic/Voice, Attach, Camera, Emoji, Menu, Back, Close, Search.
        WhatsAppCloneImageRecovery.CardNode sendBtn = new WhatsAppCloneImageRecovery.CardNode(
            3, "android.widget.ImageButton", "com.whatsapp:id/send", "Send", "",
            true, true, true, false, false, 937, 2147, 1057, 2267, 3);
        assertFalse(WhatsAppCloneImageRecovery.isScrollToBottomButtonNode(sendBtn, 0, 0, 1080, 2400, 2140));

        WhatsAppCloneImageRecovery.CardNode micBtn = new WhatsAppCloneImageRecovery.CardNode(
            4, "android.widget.ImageButton", "com.whatsapp:id/voice_note_btn", "Voice message", "",
            true, true, true, false, false, 937, 2147, 1057, 2267, 4);
        assertFalse(WhatsAppCloneImageRecovery.isScrollToBottomButtonNode(micBtn, 0, 0, 1080, 2400, 2140));

        WhatsAppCloneImageRecovery.CardNode backBtn = new WhatsAppCloneImageRecovery.CardNode(
            5, "android.widget.ImageButton", "com.whatsapp:id/back", "Back", "",
            true, true, true, false, false, 930, 1980, 1038, 2088, 5);
        assertFalse(WhatsAppCloneImageRecovery.isScrollToBottomButtonNode(backBtn, 0, 0, 1080, 2400, 2140));

        // Reject left-side or top-header buttons even if mislabeled.
        WhatsAppCloneImageRecovery.CardNode leftBtn = new WhatsAppCloneImageRecovery.CardNode(
            6, "android.widget.ImageButton", "com.whatsapp:id/scroll_bottom", "Scroll to bottom", "",
            true, true, true, false, false, 40, 1980, 148, 2088, 6);
        assertFalse(WhatsAppCloneImageRecovery.isScrollToBottomButtonNode(leftBtn, 0, 0, 1080, 2400, 2140));

        WhatsAppCloneImageRecovery.CardNode topBtn = new WhatsAppCloneImageRecovery.CardNode(
            7, "android.widget.ImageButton", "com.whatsapp:id/scroll_bottom", "Scroll to bottom", "",
            true, true, true, false, false, 930, 120, 1038, 228, 7);
        assertFalse(WhatsAppCloneImageRecovery.isScrollToBottomButtonNode(topBtn, 0, 0, 1080, 2400, 2140));
    }

    @Test
    public void detectsKeyboardObstructedPartialImageBelowLongPromptAndRejectsOldOrFutureCards() {
        // Moto G96 5G 1080x2400 with keyboard open: imeTop=1420, composerTop=1280, headerBottom=288.
        assertEquals(1280, WhatsAppCloneImageRecovery.effectiveViewportBottom(1280, 1420, 2400));
        assertEquals(1200, WhatsAppCloneImageRecovery.effectiveViewportBottom(1280, 1200, 2400));
        assertEquals(2140, WhatsAppCloneImageRecovery.effectiveViewportBottom(2140, Integer.MAX_VALUE, 2400));

        // Long collapsed Scene 59 prompt ends at y=1040; new image [42,1070][920,1600] is clipped by composer/keyboard.
        WhatsAppCloneImageRecovery.CardNode partialCurrent = new WhatsAppCloneImageRecovery.CardNode(
            0, "android.widget.ImageView", "com.whatsapp:id/image_thumb", "Generated image", "",
            true, true, true, false, false,
            42, 1070, 920, 1600, 0
        );
        assertTrue(WhatsAppCloneImageRecovery.isPartiallyVisibleImageCard(
            partialCurrent, 1040, 0, 288, 1280, 1420, 1080, 2400));

        // Once keyboard closes (composerTop=2140, imeTop=MAX_VALUE), the SAME card is fully visible (NOT partial!).
        assertFalse(WhatsAppCloneImageRecovery.isPartiallyVisibleImageCard(
            partialCurrent, 1040, 0, 288, 2140, Integer.MAX_VALUE, 1080, 2400));

        // Old Scene 58 image above Scene 59 prompt anchor MUST be rejected!
        WhatsAppCloneImageRecovery.CardNode oldScene58 = new WhatsAppCloneImageRecovery.CardNode(
            1, "android.widget.ImageView", "com.whatsapp:id/image_thumb", "Generated image", "",
            true, true, true, false, false,
            42, 420, 920, 950, 1
        );
        assertFalse(WhatsAppCloneImageRecovery.isPartiallyVisibleImageCard(
            oldScene58, 1040, 0, 288, 1280, 1420, 1080, 2400));

        // Future Scene 60 image below nextPromptTop MUST be rejected!
        WhatsAppCloneImageRecovery.CardNode futureScene60 = new WhatsAppCloneImageRecovery.CardNode(
            2, "android.widget.ImageView", "com.whatsapp:id/image_thumb", "Generated image", "",
            true, true, true, false, false,
            42, 1200, 920, 1730, 2
        );
        assertFalse(WhatsAppCloneImageRecovery.isPartiallyVisibleImageCard(
            futureScene60, 1040, 1180, 288, 1280, 1420, 1080, 2400));
    }

    @Test
    public void postSendPlannerFollowsKeyboardDismissThenScrollToBottomThenBoundedScroll() {
        assertEquals(6, WhatsAppCloneImageRecovery.MAX_SCROLL_ATTEMPTS);
        assertEquals(2, WhatsAppCloneImageRecovery.MAX_SCROLL_BOTTOM_CLICKS);

        // Priority 1: Stop immediately if full card visible or viewer open.
        assertEquals(WhatsAppCloneImageRecovery.RecoveryNavAction.NONE,
            WhatsAppCloneImageRecovery.decidePostSendRecoveryAction(
                true, true, false, true, true, false, true, true, 0, 2, 0, 2, 0, 6));
        assertEquals(WhatsAppCloneImageRecovery.RecoveryNavAction.NONE,
            WhatsAppCloneImageRecovery.decidePostSendRecoveryAction(
                true, true, true, true, false, true, true, true, 0, 2, 0, 2, 0, 6));

        // Priority 2: Dismiss open soft keyboard FIRST.
        assertEquals(WhatsAppCloneImageRecovery.RecoveryNavAction.DISMISS_KEYBOARD,
            WhatsAppCloneImageRecovery.decidePostSendRecoveryAction(
                true, true, false, true, false, true, true, true, 0, 2, 0, 2, 0, 6));

        // Priority 3: Click visible WhatsApp double-down scroll-to-bottom FAB once keyboard is closed (or dismissed max).
        assertEquals(WhatsAppCloneImageRecovery.RecoveryNavAction.TAP_SCROLL_TO_BOTTOM,
            WhatsAppCloneImageRecovery.decidePostSendRecoveryAction(
                true, false, false, true, false, true, true, true, 1, 2, 0, 2, 0, 6));
        assertEquals(WhatsAppCloneImageRecovery.RecoveryNavAction.TAP_SCROLL_TO_BOTTOM,
            WhatsAppCloneImageRecovery.decidePostSendRecoveryAction(
                true, true, false, true, false, true, true, true, 2, 2, 0, 2, 0, 6));

        // Priority 4: Bounded downward ACTION_SCROLL_FORWARD when FAB absent or exhausted.
        assertEquals(WhatsAppCloneImageRecovery.RecoveryNavAction.SCROLL_FORWARD,
            WhatsAppCloneImageRecovery.decidePostSendRecoveryAction(
                true, false, false, true, false, true, true, true, 1, 2, 2, 2, 0, 6));
        assertEquals(WhatsAppCloneImageRecovery.RecoveryNavAction.SCROLL_FORWARD,
            WhatsAppCloneImageRecovery.decidePostSendRecoveryAction(
                true, false, false, true, false, false, false, true, 0, 2, 0, 2, 5, 6));

        // Priority 5: EXHAUSTED once all bounded clicks and scrolls are spent.
        assertEquals(WhatsAppCloneImageRecovery.RecoveryNavAction.EXHAUSTED,
            WhatsAppCloneImageRecovery.decidePostSendRecoveryAction(
                true, false, false, true, false, true, true, true, 1, 2, 2, 2, 6, 6));
    }

    @Test
    public void longCollapsedPromptAnchorsAccuratelyAndReconcilesChatRecoverySafely() {
        // Long collapsed 82-char outgoing prompt matches Scene 59 uniquely with neighbor protection.
        String collapsed82 = SCENE_59_PROMPT.substring(0, 82);
        assertTrue(WhatsAppCloneImageRecovery.isSubmittedPromptWithNeighbors(
            SCENE_59_PROMPT, collapsed82 + "… Read more", SCENE_58_PROMPT, SCENE_60_PROMPT));
        assertTrue(WhatsAppCloneImageRecovery.isSubmittedPromptWithNeighbors(
            SCENE_59_PROMPT, collapsed82 + "… और पढ़ें", SCENE_58_PROMPT, SCENE_60_PROMPT));

        // Safe recovery from WhatsApp Clone Chats screen allowed up to MAX_CHAT_RECOVERY_ATTEMPTS (2).
        assertEquals(2, WhatsAppCloneImageRecovery.MAX_CHAT_RECOVERY_ATTEMPTS);
        assertTrue(WhatsAppCloneImageRecovery.shouldAttemptSafeMetaAiChatRecovery(true, false, true, 0, 2));
        assertTrue(WhatsAppCloneImageRecovery.shouldAttemptSafeMetaAiChatRecovery(true, false, true, 1, 2));
        assertFalse(WhatsAppCloneImageRecovery.shouldAttemptSafeMetaAiChatRecovery(true, false, true, 2, 2));
        assertFalse(WhatsAppCloneImageRecovery.shouldAttemptSafeMetaAiChatRecovery(true, true, true, 0, 2));
        assertFalse(WhatsAppCloneImageRecovery.shouldAttemptSafeMetaAiChatRecovery(true, false, false, 0, 2));
        assertFalse(WhatsAppCloneImageRecovery.shouldAttemptSafeMetaAiChatRecovery(false, false, true, 0, 2));
    }

    @Test
    public void verifiesSceneAssistAndAccessibilityServiceWiringForV1553() throws Exception {
        File assistFile = resolveProjectFile(
            "app/src/main/java/com/jarvis/ai/WhatsAppCloneSceneAssist.java",
            "src/main/java/com/jarvis/ai/WhatsAppCloneSceneAssist.java");
        String assistSrc = new String(Files.readAllBytes(assistFile.toPath()), StandardCharsets.UTF_8);
        assertTrue(assistSrc.contains("inspect(service, prompt, prevPrompt, nextPrompt)"));
        assertTrue(assistSrc.contains("dismissCloneSoftKeyboardSafely("));
        assertTrue(assistSrc.contains("tapCloneScrollToBottomButton("));
        assertTrue(assistSrc.contains("decidePostSendRecoveryAction("));
        assertTrue(assistSrc.contains("shouldAttemptSafeMetaAiChatRecovery("));
        assertTrue(assistSrc.contains("EVENT_SCROLL_TO_BOTTOM_CLICKED"));
        assertTrue(assistSrc.contains("EVENT_KEYBOARD_DISMISSED"));
        assertTrue(assistSrc.contains("EVENT_PARTIAL_IMAGE_DETECTED"));
        assertTrue(assistSrc.contains("EVENT_CHAT_RECOVERED_FROM_CHATS"));

        File svcFile = resolveProjectFile(
            "app/src/main/java/com/jarvis/ai/JarvisAccessibilityService.java",
            "src/main/java/com/jarvis/ai/JarvisAccessibilityService.java");
        String svcSrc = new String(Files.readAllBytes(svcFile.toPath()), StandardCharsets.UTF_8);
        assertTrue(svcSrc.contains("dismissCloneSoftKeyboardSafely("));
        assertTrue(svcSrc.contains("tapCloneScrollToBottomButton("));
        assertTrue(svcSrc.contains("DisplayManager.class"));
        assertTrue(svcSrc.contains("6500L"));
    }

    @Test
    public void preserves58VerifiedImagesScene59ResumeV1550V1552AndUpgradesToV1553() throws Exception {
        JSONObject artifacts = buildProjectWith58VerifiedAndScene59Pending();
        assertEquals(58, artifacts.getJSONArray("generatedImages").length());
        assertEquals(132, artifacts.getJSONArray("imagePrompts").length());
        assertEquals(132, artifacts.getJSONArray("animationPrompts").length());
        assertEquals(59, artifacts.getInt("currentScene"));
        assertTrue(WhatsAppCloneImageRecovery.isSceneImageRecordVerified(artifacts, 58, true, 150_000L));
        assertFalse(WhatsAppCloneImageRecovery.isSceneImageRecordVerified(artifacts, 59, true, 150_000L));

        // V1550 strict gate: Scene 59 already submitted -> blocks resend; Scene 60 blocked until Scene 59 verified.
        assertFalse(WhatsAppCloneImageRecovery.canFillOrSendScenePrompt(59, 58, true, true, true, false).allowed);
        assertFalse(WhatsAppCloneImageRecovery.canFillOrSendScenePrompt(60, 58, true, true, false, false).allowed);

        // V1552 single-Back viewer continuation preserved.
        assertEquals(1, WhatsAppCloneImageRecovery.MAX_AUTO_BACK_ATTEMPTS);
        assertTrue(WhatsAppCloneImageRecovery.shouldContinueToNextScene(58, 132, 58, true, true, true, false));
        assertTrue(WhatsAppCloneImageRecovery.shouldContinueToNextScene(59, 132, 59, true, true, true, false));

        // Version 1555 & engine V1028 & hardened CI gate checks.
        assertEquals("V1028", JarvisVersionInfo.ENGINE_VERSION);
        assertEquals(1028, JarvisVersionInfo.ENGINE_CODE);
        assertEquals(1555, JarvisVersionInfo.DEFAULT_PACKAGE_VERSION_CODE);
        assertEquals("1.0.1555", JarvisVersionInfo.DEFAULT_PACKAGE_VERSION_NAME);

        File gradleFile = resolveProjectFile("app/build.gradle", "build.gradle");
        String gradle = new String(Files.readAllBytes(gradleFile.toPath()), StandardCharsets.UTF_8);
        assertTrue(gradle.contains("getOrElse('1555')"));

        File ymlFile = resolveProjectFile(".github/workflows/android.yml", "../.github/workflows/android.yml");
        String yml = new String(Files.readAllBytes(ymlFile.toPath()), StandardCharsets.UTF_8);
        assertTrue(yml.contains("1555"));
        assertTrue(yml.contains("WhatsAppCloneV1553KeyboardAndScrollRecoveryTest"));
        assertTrue(yml.contains("JARVIS_EXPECTED_DEBUG_SIGNER_SHA256"));
        assertTrue(yml.contains("RESTORED_KEY_SHA256"));
    }
}
