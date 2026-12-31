package com.jarvis.ai;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import org.junit.Test;

/**
 * JARVIS V1554 regression tests for automatic Android 16 (Moto G96 5G / Gboard)
 * keyboard dismissal using multi-signal detection and the verified bottom-right
 * navigation-bar keyboard-hide down arrow — strictly WITHOUT automatic scrolling,
 * swipe gestures, WhatsApp scroll-to-bottom taps, or GLOBAL_ACTION_BACK.
 */
public class WhatsAppCloneV1554KeyboardHideArrowTest {

    private static File resolveProjectFile(String relativeFromRoot, String relativeFromApp) {
        File f = new File(relativeFromApp);
        if (f.exists()) return f;
        f = new File(relativeFromRoot);
        if (f.exists()) return f;
        return new File("../" + relativeFromRoot);
    }

    @Test
    public void multiSignalKeyboardDetectionDoesNotRelySolelyOnTypeInputMethod() {
        // 1. Classic TYPE_INPUT_METHOD visible.
        WhatsAppCloneImageRecovery.KeyboardState imeOnly =
            WhatsAppCloneImageRecovery.detectKeyboardOpenMultiSignal(true, false, 2260, 2400, 2400);
        assertTrue(imeOnly.open);
        assertTrue(imeOnly.imeWindowVisible);
        assertFalse(imeOnly.composerLifted);

        // 2. Android 16 case where TYPE_INPUT_METHOD is FALSE, but nav-bar down arrow is visible.
        WhatsAppCloneImageRecovery.KeyboardState navArrowOnly =
            WhatsAppCloneImageRecovery.detectKeyboardOpenMultiSignal(false, true, 2260, 2400, 2400);
        assertTrue(navArrowOnly.open);
        assertFalse(navArrowOnly.imeWindowVisible);
        assertTrue(navArrowOnly.navHideArrowVisible);

        // 3. Android 16 Gboard case where TYPE_INPUT_METHOD is FALSE, but composer lifted to y=1420.
        WhatsAppCloneImageRecovery.KeyboardState liftedOnly =
            WhatsAppCloneImageRecovery.detectKeyboardOpenMultiSignal(false, false, 1420, 2400, 2400);
        assertTrue(liftedOnly.open);
        assertTrue(liftedOnly.composerLifted);

        // 4. adjustResize window shrink where appWindowBottom=1480 on 2400px display.
        WhatsAppCloneImageRecovery.KeyboardState shrunkOnly =
            WhatsAppCloneImageRecovery.detectKeyboardOpenMultiSignal(false, false, 2260, 1480, 2400);
        assertTrue(shrunkOnly.open);
        assertTrue(shrunkOnly.windowShrunk);

        // 5. Truly closed: ALL 4 signals false.
        WhatsAppCloneImageRecovery.KeyboardState closed =
            WhatsAppCloneImageRecovery.detectKeyboardOpenMultiSignal(false, false, 2260, 2400, 2400);
        assertFalse(closed.open);
        assertFalse(closed.imeWindowVisible);
        assertFalse(closed.navHideArrowVisible);
        assertFalse(closed.composerLifted);
        assertFalse(closed.windowShrunk);
    }

    @Test
    public void navBarKeyboardHideArrowDetectorMatchesBottomRightDownArrowAndRejectsOtherButtons() {
        // Explicit SystemUI / Android 16 bottom-right keyboard-hide down arrow.
        assertTrue(WhatsAppCloneImageRecovery.isNavBarKeyboardHideArrowNode(
            "com.android.systemui", "com.android.systemui:id/input_method_nav_back", "Back",
            910, 2260, 1040, 2390, 1080, 2400, true, true));

        assertTrue(WhatsAppCloneImageRecovery.isNavBarKeyboardHideArrowNode(
            "com.android.systemui", "com.android.systemui:id/ime_hide", "",
            910, 2260, 1040, 2390, 1080, 2400, true, true));

        assertTrue(WhatsAppCloneImageRecovery.isNavBarKeyboardHideArrowNode(
            "com.google.android.inputmethod.latin", "", "Hide keyboard",
            900, 2256, 1050, 2395, 1080, 2400, true, true));

        assertTrue(WhatsAppCloneImageRecovery.isNavBarKeyboardHideArrowNode(
            "com.android.systemui", "", "कीबोर्ड छिपाएं",
            900, 2256, 1050, 2395, 1080, 2400, true, true));

        // SystemUI rotated Back button inside bottom-right nav bar slot.
        assertTrue(WhatsAppCloneImageRecovery.isNavBarKeyboardHideArrowNode(
            "com.android.systemui", "com.android.systemui:id/back", "Back",
            910, 2260, 1040, 2390, 1080, 2400, true, true));

        // Reject left-side Back arrow!
        assertFalse(WhatsAppCloneImageRecovery.isNavBarKeyboardHideArrowNode(
            "com.android.systemui", "com.android.systemui:id/back", "Back",
            40, 2260, 170, 2390, 1080, 2400, true, true));

        // Reject chat-header Back arrow!
        assertFalse(WhatsAppCloneImageRecovery.isNavBarKeyboardHideArrowNode(
            "com.whatsapp", "com.whatsapp:id/back", "Back",
            910, 120, 1040, 220, 1080, 2400, true, true));

        // Reject IME/language switcher, Home, Recents, Send, Mic.
        assertFalse(WhatsAppCloneImageRecovery.isNavBarKeyboardHideArrowNode(
            "com.android.systemui", "com.android.systemui:id/ime_switcher", "Choose input method",
            910, 2260, 1040, 2390, 1080, 2400, true, true));
        assertFalse(WhatsAppCloneImageRecovery.isNavBarKeyboardHideArrowNode(
            "com.android.systemui", "com.android.systemui:id/home", "Home",
            910, 2260, 1040, 2390, 1080, 2400, true, true));
        assertFalse(WhatsAppCloneImageRecovery.isNavBarKeyboardHideArrowNode(
            "com.whatsapp", "com.whatsapp:id/send", "Send",
            930, 2250, 1050, 2370, 1080, 2400, true, true));
        assertFalse(WhatsAppCloneImageRecovery.isNavBarKeyboardHideArrowNode(
            "com.android.systemui", "com.android.systemui:id/ime_hide", "Hide keyboard",
            910, 2260, 1040, 2390, 1080, 2400, false, true));
    }

    @Test
    public void computesVerifiedBottomRightNavBarCoordinatesOnlyWhenKeyboardOpen() {
        // Closed keyboard -> refuse any tap!
        WhatsAppCloneImageRecovery.SafeTapPoint closed =
            WhatsAppCloneImageRecovery.computeNavBarKeyboardHideTapPoint(
                910, 2260, 1040, 2390, 0, 2256, 1080, 2400, 1080, 2400, false);
        assertFalse(closed.valid);
        assertEquals("KEYBOARD_NOT_VERIFIED_OPEN", closed.reason);

        // Pass 1: exact verified node bounds in bottom-right corner.
        WhatsAppCloneImageRecovery.SafeTapPoint fromNode =
            WhatsAppCloneImageRecovery.computeNavBarKeyboardHideTapPoint(
                910, 2260, 1040, 2390, 0, 2256, 1080, 2400, 1080, 2400, true);
        assertTrue(fromNode.valid);
        assertEquals("NAV_NODE_BOUNDS", fromNode.coordMode);
        assertEquals(975, fromNode.x);
        assertEquals(2325, fromNode.y);

        // Pass 2: real TYPE_NAVIGATION_BAR bounds fallback when node missing (or misplaced left).
        WhatsAppCloneImageRecovery.SafeTapPoint fromNav =
            WhatsAppCloneImageRecovery.computeNavBarKeyboardHideTapPoint(
                40, 2260, 170, 2390, 0, 2256, 1080, 2400, 1080, 2400, true);
        assertTrue(fromNav.valid);
        assertEquals("NAV_BAR_BOTTOM_RIGHT", fromNav.coordMode);
        assertTrue(fromNav.x >= Math.round(1080 * 0.82f) && fromNav.x < 1080);
        assertEquals(2328, fromNav.y);

        // Pass 3: Android 16 Moto G96 5G 1080x2400 fallback when both node and nav bar bounds absent.
        WhatsAppCloneImageRecovery.SafeTapPoint fallback =
            WhatsAppCloneImageRecovery.computeNavBarKeyboardHideTapPoint(
                0, 0, 0, 0, 0, 0, 0, 0, 1080, 2400, true);
        assertTrue(fallback.valid);
        assertEquals("ANDROID16_NAV_DOWN_ARROW_FALLBACK", fallback.coordMode);
        assertEquals(972, fallback.x);
        assertEquals(2323, fallback.y);
    }

    @Test
    public void confirmsKeyboardClosedOnlyWhenAllSignalsClearAndMetaAiChatStaysOpen() {
        WhatsAppCloneImageRecovery.KeyboardState closed =
            WhatsAppCloneImageRecovery.detectKeyboardOpenMultiSignal(false, false, 2260, 2400, 2400);
        WhatsAppCloneImageRecovery.KeyboardState stillOpen =
            WhatsAppCloneImageRecovery.detectKeyboardOpenMultiSignal(false, false, 1450, 2400, 2400);

        assertTrue(WhatsAppCloneImageRecovery.isKeyboardConfirmedClosed(closed, true));
        assertFalse(WhatsAppCloneImageRecovery.isKeyboardConfirmedClosed(closed, false));
        assertFalse(WhatsAppCloneImageRecovery.isKeyboardConfirmedClosed(stillOpen, true));
        assertFalse(WhatsAppCloneImageRecovery.isKeyboardConfirmedClosed(null, true));
    }

    @Test
    public void enforcesStrictNoScrollNoSwipeNoScrollButtonAndNoBackKeyboardDismissRules() throws Exception {
        File assistFile = resolveProjectFile(
            "app/src/main/java/com/jarvis/ai/WhatsAppCloneSceneAssist.java",
            "src/main/java/com/jarvis/ai/WhatsAppCloneSceneAssist.java");
        String assistSrc = new String(Files.readAllBytes(assistFile.toPath()), StandardCharsets.UTF_8);

        for (String line : assistSrc.split("\n")) {
            String t = line.trim();
            if (t.startsWith("//") || t.startsWith("*")) continue;
            assertFalse("V1554 forbids ACTION_SCROLL_FORWARD in Stage 3: " + t,
                t.contains("ACTION_SCROLL_FORWARD"));
            assertFalse("V1554 forbids tapping scroll-to-bottom button in Stage 3: " + t,
                t.contains("tapCloneScrollToBottomButton("));
            assertFalse("V1554 forbids GLOBAL_ACTION_BACK in WhatsAppCloneSceneAssist: " + t,
                t.contains("GLOBAL_ACTION_BACK"));
        }
        assertTrue(assistSrc.contains("detectCloneKeyboardState("));
        assertTrue(assistSrc.contains("EVENT_KEYBOARD_HIDE_ARROW_FOUND"));
        assertTrue(assistSrc.contains("EVENT_KEYBOARD_HIDE_ARROW_TAPPED"));
        assertTrue(assistSrc.contains("EVENT_KEYBOARD_VERIFIED_CLOSED"));

        File svcFile = resolveProjectFile(
            "app/src/main/java/com/jarvis/ai/JarvisAccessibilityService.java",
            "src/main/java/com/jarvis/ai/JarvisAccessibilityService.java");
        String svcSrc = new String(Files.readAllBytes(svcFile.toPath()), StandardCharsets.UTF_8);
        int start = svcSrc.indexOf("String dismissCloneSoftKeyboardSafely(");
        int end = svcSrc.indexOf("private boolean dispatchVerifiedNavBarTap(", start);
        assertTrue(start > 0 && end > start);
        String dismissBody = svcSrc.substring(start, end);
        assertFalse("Keyboard dismiss MUST NOT call performGlobalAction(GLOBAL_ACTION_BACK)",
            dismissBody.contains("performGlobalAction(GLOBAL_ACTION_BACK)"));
        assertTrue(dismissBody.contains("computeNavBarKeyboardHideTapPoint("));
        assertTrue(dismissBody.contains("dispatchVerifiedNavBarTap("));
        assertTrue(dismissBody.contains("isKeyboardConfirmedClosed("));
    }

    @Test
    public void preservesV1550ToV1552EngineV1028AndUpgradesToV1554() throws Exception {
        assertEquals("V1028", JarvisVersionInfo.ENGINE_VERSION);
        assertEquals(1028, JarvisVersionInfo.ENGINE_CODE);
        assertEquals(1554, JarvisVersionInfo.DEFAULT_PACKAGE_VERSION_CODE);
        assertEquals("1.0.1554", JarvisVersionInfo.DEFAULT_PACKAGE_VERSION_NAME);

        // V1550 strict gate preserved.
        assertFalse(WhatsAppCloneImageRecovery.canFillOrSendScenePrompt(60, 58, true, true, false, false).allowed);
        // V1552 single-Back viewer exit preserved.
        assertEquals(1, WhatsAppCloneImageRecovery.MAX_AUTO_BACK_ATTEMPTS);
        assertTrue(WhatsAppCloneImageRecovery.shouldContinueToNextScene(59, 132, 59, true, true, true, false));

        File gradleFile = resolveProjectFile("app/build.gradle", "build.gradle");
        String gradle = new String(Files.readAllBytes(gradleFile.toPath()), StandardCharsets.UTF_8);
        assertTrue(gradle.contains("getOrElse('1554')"));

        File ymlFile = resolveProjectFile(".github/workflows/android.yml", "../.github/workflows/android.yml");
        String yml = new String(Files.readAllBytes(ymlFile.toPath()), StandardCharsets.UTF_8);
        assertTrue(yml.contains("1554"));
        assertTrue(yml.contains("WhatsAppCloneV1554KeyboardHideArrowTest"));
        assertTrue(yml.contains("JARVIS_EXPECTED_DEBUG_SIGNER_SHA256"));
        assertTrue(yml.contains("RESTORED_KEY_SHA256"));
    }
}
