package com.jarvis.ai;

import java.util.Arrays;
import org.junit.Test;
import static org.junit.Assert.*;

public class ChatGptClipboardCaptureTest {
    private AutomationDriver.UiElementInfo element(String desc, int y) {
        return new AutomationDriver.UiElementInfo("", "View", desc, "", "",
            true, false, false, true, 10, y, 100, y + 40);
    }

    @Test public void picksLatestFullMessageNotCodeBlock() {
        AutomationDriver.UiElementInfo old = element("Copy", 100);
        AutomationDriver.UiElementInfo latest = element("Copy", 400);
        assertSame(latest, ChatGptClipboardCapture.latestCopy(Arrays.asList(
            old, element("Read aloud", 100), element("Share", 100),
            latest, element("Read aloud", 400), element("Share", 400),
            element("Copy", 700))));
    }

    @Test public void rejectsIncompleteRowAndStreamingAndScrollButton() {
        AutomationDriver.UiElementInfo copy = element("Copy", 100);
        assertNull(ChatGptClipboardCapture.latestCopy(Arrays.asList(copy)));
        assertNull(ChatGptClipboardCapture.latestCopy(Arrays.asList(copy,
            element("Read aloud", 100), element("Share", 100), element("Stop generating", 200))));
        assertNull(ChatGptClipboardCapture.latestCopy(Arrays.asList(copy,
            element("Read aloud", 100), element("Share", 100), element("Scroll to bottom", 200))));
    }

    @Test public void tailOnlyViewportStillRequestsFullMessageCopy() {
        assertTrue(ChatGptClipboardCapture.shouldTryFullCopy("Add subtle sound effects and clear the page.\"}]}"));
        assertTrue(ChatGptClipboardCapture.shouldTryFullCopy("{\"prompts\":[{"));
        assertFalse(ChatGptClipboardCapture.shouldTryFullCopy(
            "{\"prompts\":[{\"scene_number\":3,\"prompt\":\"Animate the original scene.\"}]}"));
    }

    @Test public void acceptsOnlyFreshTimestamp() {
        assertFalse(ChatGptClipboardCapture.fresh(999, 1000, 1200));
        assertFalse(ChatGptClipboardCapture.fresh(1201, 1000, 1200));
        assertTrue(ChatGptClipboardCapture.fresh(1001, 1000, 1200));
        assertFalse(ChatGptClipboardCapture.fresh(0, 0, 1200));
    }

    @Test public void chatGptMarkdownCopyBracketsAndDoubledQuoteEscapes() {
        String raw = "{\"prompts\":\\[{\"scene_number\":1,\"prompt\":\"Display the exact Hindi text \\\\\"भाई सुनो…\\\\\" in navy blue.\"}\\]}";
        ChatGptPromptNormalizer.NormalizationResult result =
            ChatGptPromptNormalizer.normalizeCopiedScene(raw, 1, false);
        assertTrue(result.diagnostic, result.ok);
        assertEquals("Display the exact Hindi text \"भाई सुनो…\" in navy blue.", result.promptText);
        assertEquals(ChatGptResponseVerification.JsonState.COMPLETE_JSON,
            ChatGptResponseVerification.inspectJsonCompleteness(raw));
    }

    @Test public void onlyStructuralEscapesDoNotChangeValidPromptEscapes() {
        String raw = "{\"prompts\":\\[{\"scene_number\":1,\"prompt\":\"Use literal path C:\\\\test and \\\"Hindi\\\" text.\"}\\]}";
        ChatGptPromptNormalizer.NormalizationResult result =
            ChatGptPromptNormalizer.normalizeCopiedScene(raw, 1, false);
        assertTrue(result.diagnostic, result.ok);
        assertEquals("Use literal path C:\\test and \"Hindi\" text.", result.promptText);
    }

    @Test public void validPromptUnchangedAndTruncatedOrWrongSceneRejected() {
        String valid = "{\"prompts\":[{\"scene_number\":1,\"prompt\":\"Keep [brackets] and C:\\\\test.\"}]}";
        assertEquals(valid, ChatGptPromptNormalizer.normalizeCopiedTransport(valid));
        assertFalse(ChatGptPromptNormalizer.normalizeCopiedScene(valid.substring(0, valid.length()-1), 1, false).ok);
        assertFalse(ChatGptPromptNormalizer.normalizeCopiedScene(valid, 2, false).ok);
        assertFalse(ChatGptPromptNormalizer.normalizeCopiedScene(
            "{\"prompts\":\\[{\"scene_number\":1,\"prompt\":\"A valid first item.\"},{\"scene_number\":2,\"prompt\":\"Second item.\"}\\]}", 1, false).ok);
    }

    @Test public void jsonValidationRejectsWrongShapeAndScene() {
        assertTrue(ChatGptPromptNormalizer.normalizeSingleScene(
            "{\"prompts\":[{\"scene_number\":1,\"prompt\":\"Create a Hindi headline with clean cyan arrows.\"}]}", 1, false).ok);
        assertFalse(ChatGptPromptNormalizer.normalizeSingleScene(
            "{\"prompts\":[{\"scene_number\":2,\"prompt\":\"Wrong scene.\"}]}", 1, false).ok);
        assertFalse(ChatGptPromptNormalizer.normalizeSingleScene(
            "{\"prompts\":[{\"scene_number\":1,\"prompt\":123}]}", 1, false).ok);
        assertFalse(ChatGptPromptNormalizer.normalizeSingleScene(
            "{\"prompts\":[{\"scene_number\":1.5,\"prompt\":\"Wrong scene.\"}]}", 1, false).ok);
        assertFalse(ChatGptPromptNormalizer.normalizeSingleScene(
            "{\"prompts\":[{\"scene_number\":1,\"prompt\":\"\"}]}", 1, false).ok);
        assertFalse(ChatGptPromptNormalizer.normalizeSingleScene(
            "{\"prompts\":[{\"scene_number\":1,\"prompt\":\"Incomplete", 1, false).ok);
    }
}
