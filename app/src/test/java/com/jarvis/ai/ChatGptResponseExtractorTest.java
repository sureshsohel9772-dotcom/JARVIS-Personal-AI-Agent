package com.jarvis.ai;

import com.jarvis.ai.ChatGptResponseExtractor.ExtractionResult;
import com.jarvis.ai.ChatGptResponseExtractor.ResponseSegment;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * Unit tests for ChatGPT visible node segmentation, user-vs-assistant separation,
 * UI chrome filtering, and empty/pending state detection.
 */
public class ChatGptResponseExtractorTest {

    @Test
    public void separatesUserBubbleAndUiChromeFromAssistantResponseUsingSubmittedPrompt() {
        String prompt = "Analyze this Hindi script and output scene image prompts:\nScene 1: Surya Urja";
        List<ResponseSegment> segments = Arrays.asList(
            new ResponseSegment("ChatGPT", "com.openai.chatgpt:id/toolbar_title", "TextView", 120, 40, 420, 110, false, false),
            new ResponseSegment("Temporary", "", "TextView", 820, 40, 1020, 110, true, false),
            new ResponseSegment(
                "Analyze this Hindi script and output scene image prompts:\nScene 1: Surya Urja",
                "", "TextView", 220, 260, 1020, 440, false, true
            ),
            new ResponseSegment(
                "Scene 1 Image: 16:9 4K golden solar corona shining over deep space background.\nScene 2 Image: Clean infographic showing magnetic field shields around Earth.",
                "", "TextView", 60, 480, 1010, 920, false, true
            ),
            new ResponseSegment("Copy", "", "Button", 80, 940, 200, 1000, true, true),
            new ResponseSegment("Read aloud", "", "Button", 220, 940, 380, 1000, true, true),
            new ResponseSegment("ChatGPT can make mistakes. Check important info.", "", "TextView", 120, 1810, 960, 1860, false, false),
            new ResponseSegment("Ask anything", "", "TextView", 140, 1920, 700, 2020, false, false)
        );

        ExtractionResult res = ChatGptResponseExtractor.extractAssistantResponse(
            segments,
            "",
            prompt,
            1080,
            2100,
            1880
        );

        assertFalse(res.pendingOnly);
        assertFalse(res.userPromptOnly);
        assertTrue(res.assistantText.contains("Scene 1 Image: 16:9 4K golden solar corona"));
        assertTrue(res.assistantText.contains("Scene 2 Image: Clean infographic"));
        assertFalse(res.assistantText.contains("Analyze this Hindi script"));
        assertFalse(res.assistantText.contains("ChatGPT can make mistakes"));
        assertFalse(res.assistantText.contains("Read aloud"));
        assertFalse(res.assistantText.contains("Ask anything"));
        assertFalse(res.assistantText.contains("Temporary"));
    }

    @Test
    public void separatesRightAlignedUserBubbleWhenSubmittedPromptIsEmptyForDashboardCapture() {
        List<ResponseSegment> segments = Arrays.asList(
            new ResponseSegment("ChatGPT", "", "TextView", 120, 40, 420, 110, false, false),
            new ResponseSegment("Create 2 cinematic animation prompts for space video", "", "TextView", 340, 300, 1020, 410, false, true),
            new ResponseSegment("Scene 1 Animation: Slow cosmic push-in, subtle star shimmer, no voiceover.", "", "TextView", 56, 460, 990, 620, false, true),
            new ResponseSegment("Scene 2 Animation: Smooth orbital camera sweep with soft whoosh SFX.", "", "TextView", 56, 650, 990, 810, false, true),
            new ResponseSegment("Good response", "", "Button", 300, 840, 440, 900, true, true),
            new ResponseSegment("ChatGPT can make mistakes. Check important info.", "", "TextView", 120, 1800, 960, 1850, false, false)
        );

        ExtractionResult res = ChatGptResponseExtractor.extractAssistantResponse(
            segments,
            "",
            "",
            1080,
            2100,
            1880
        );

        assertFalse(res.pendingOnly);
        assertFalse(res.userPromptOnly);
        assertTrue(res.assistantText.startsWith("Scene 1 Animation:"));
        assertTrue(res.assistantText.contains("Scene 2 Animation:"));
        assertFalse(res.assistantText.contains("Create 2 cinematic animation prompts"));
        assertFalse(res.assistantText.contains("Good response"));
    }

    @Test
    public void detectsPendingThinkingAndUserPromptOnlyEmptyScreens() {
        ExtractionResult thinkingRes = ChatGptResponseExtractor.extractAssistantResponse(
            Arrays.asList(
                new ResponseSegment("ChatGPT", "", "TextView", 120, 40, 420, 110, false, false),
                new ResponseSegment("Thinking...", "", "TextView", 60, 460, 400, 520, false, true)
            ),
            "",
            "",
            1080,
            2100,
            1880
        );
        assertTrue(thinkingRes.assistantText.isEmpty());
        assertTrue(thinkingRes.pendingOnly);

        ExtractionResult promptOnlyRes = ChatGptResponseExtractor.extractAssistantResponse(
            Collections.singletonList(
                new ResponseSegment("Generate scene prompts for Hindi script", "", "TextView", 320, 320, 1020, 420, false, true)
            ),
            "",
            "Generate scene prompts for Hindi script",
            1080,
            2100,
            1880
        );
        assertTrue(promptOnlyRes.assistantText.isEmpty());
        assertTrue(promptOnlyRes.userPromptOnly);
    }

    @Test
    public void stripsMultiLineBaselineAndWrappedSubmittedPromptInFlatFallback() {
        String baseline = "Previous answer line 1\nPrevious answer line 2";
        String prompt = "Line A of prompt\nLine B of prompt";
        String raw = baseline + "\n" + prompt
            + "\nThought for 3s\nScene 1 Image: Crisp 4K diagram of Earth axis.\nCopy code\nChatGPT can make mistakes. Check important info.";

        String extracted = ChatGptResponseExtractor.extractAssistantResponseFromFlatText(
            raw,
            baseline,
            prompt
        );

        assertEquals("Scene 1 Image: Crisp 4K diagram of Earth axis.", extracted);
    }
}
