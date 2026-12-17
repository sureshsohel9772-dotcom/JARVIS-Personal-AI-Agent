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
    public void copyOnlyActionBarMustNotMisclassifyUserMessageAsAssistantResponse() {
        List<ResponseSegment> segments = Arrays.asList(
            new ResponseSegment(
                "IMPORTANT JSON REPAIR RETRY: Your previous response was invalid. Return ONLY one syntactically valid JSON object.",
                "", "TextView", 320, 300, 1020, 430, false, true,
                7, 0, 260, 1080, 520, false, false
            ),
            // ChatGPT also exposes Copy on user messages. Copy alone is not proof of an assistant turn.
            new ResponseSegment(
                "Copy", "", "Button", 330, 440, 430, 490, true, true,
                7, 0, 260, 1080, 520, true, true
            )
        );

        ExtractionResult result = ChatGptResponseExtractor.extractAssistantResponse(
            segments, "", "", 1080, 2100, 1880
        );

        assertTrue(result.assistantText.isEmpty());
        assertTrue(result.userPromptOnly);
        assertFalse(result.pendingOnly);
    }

    @Test
    public void rightAlignedUserMessageInsideClickableWrapperIsNotCapturedAsAssistant() {
        List<ResponseSegment> segments = Arrays.asList(
            new ResponseSegment(
                "IMPORTANT JSON REPAIR RETRY: Your previous response was invalid. Return ONLY one syntactically valid JSON object.",
                "", "TextView", 320, 300, 1020, 430, false, true,
                7, 0, 260, 1080, 520, false, true
            ),
            new ResponseSegment(
                "Copy", "", "Button", 330, 440, 430, 490, true, true,
                7, 0, 260, 1080, 520, true, true
            )
        );

        ExtractionResult result = ChatGptResponseExtractor.extractAssistantResponse(
            segments, "", "", 1080, 2100, 1880
        );

        assertTrue(result.assistantText.isEmpty());
        assertTrue(result.userPromptOnly);
        assertFalse(result.pendingOnly);
    }

    @Test
    public void excludesExactJarvisJsonRepairPromptAndCapturesOnlyAssistantJson() {
        String submittedPrompt =
            "IMPORTANT JSON REPAIR RETRY: Your previous response was invalid. "
                + "Return ONLY one syntactically valid JSON object.";
        String assistantJson =
            "{\\"prompts\\":[{\\"scene_number\\":1,\\"prompt\\":\\"Clean 16:9 Hindi infographic visual.\\"}]}";
        List<ResponseSegment> segments = Arrays.asList(
            new ResponseSegment(
                submittedPrompt, "", "TextView", 320, 300, 1020, 430,
                false, true, 7, 0, 260, 1080, 520, false, true
            ),
            new ResponseSegment(
                assistantJson, "", "TextView", 56, 560, 1020, 900,
                false, true, 8, 0, 540, 1080, 980, false, false
            ),
            new ResponseSegment(
                "Read aloud", "", "Button", 60, 920, 200, 980,
                true, true, 8, 0, 540, 1080, 1000, true, false
            )
        );

        ExtractionResult result = ChatGptResponseExtractor.extractAssistantResponse(
            segments, "", submittedPrompt, 1080, 2100, 1880
        );

        assertFalse(result.pendingOnly);
        assertFalse(result.userPromptOnly);
        assertTrue(result.assistantText.contains("\\"scene_number\\":1"));
        assertTrue(result.assistantText.contains("Clean 16:9 Hindi infographic visual."));
        assertFalse(result.assistantText.contains("IMPORTANT JSON REPAIR RETRY"));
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

    @Test
    public void excludesMoreActionsCopyShareAndSubscriptionBannersWhilePreservingHindiMultilineResponse() {
        List<ResponseSegment> segments = Arrays.asList(
            new ResponseSegment("ChatGPT", "com.openai.chatgpt:id/toolbar_title", "TextView", 120, 40, 420, 110, false, false, -1, 0, 0, 0, 0, false),
            new ResponseSegment("Get Plus", "com.openai.chatgpt:id/upsell_pill", "Button", 740, 40, 1020, 110, true, false, -1, 0, 0, 0, 0, false),
            // Full-width LazyColumn row (0..1080) holding a right-aligned user bubble (300..1020)
            new ResponseSegment(
                "सूर्य नमस्कार वीडियो के लिए 2 हिंदी इमेज प्रॉम्प्ट बनाओ।",
                "", "TextView", 300, 220, 1020, 320, false, true, 0, 0, 200, 1080, 340, false
            ),
            // Assistant container (containerId=1) with Hindi multiline paragraphs + action bar ("Copy", "Share", "More actions")
            new ResponseSegment(
                "दृश्य 1: सुबह के सुनहरे आकाश में सूर्य की किरणें पर्वत शिखर पर पड़ती हुईं।",
                "", "android.webkit.WebView", 56, 380, 1020, 560, false, true, 1, 0, 360, 1080, 1120, true
            ),
            new ResponseSegment(
                "दृश्य 2: शांत आंगन में योग अभ्यास का वाइड शॉट, प्राकृतिक प्रकाश और 16:9 सिनेमैटिक फ्रेम।\nप्राकृतिक रंग और कोमल छाया।",
                "", "android.widget.TextView", 56, 580, 1020, 820, true, true, 1, 0, 360, 1080, 1120, false
            ),
            new ResponseSegment("Copy", "", "Button", 60, 850, 170, 920, true, true, 1, 0, 360, 1080, 1120, true),
            new ResponseSegment("Share", "", "Button", 190, 850, 310, 920, true, true, 1, 0, 360, 1080, 1120, true),
            new ResponseSegment("More actions", "", "ImageButton", 330, 850, 450, 920, true, true, 1, 0, 360, 1080, 1120, true),
            new ResponseSegment("1 / 2", "", "TextView", 840, 850, 980, 920, false, true, 1, 0, 360, 1080, 1120, false),
            // Subscription / Upgrade promo card container (containerId=2) below assistant turn
            new ResponseSegment("Upgrade to ChatGPT Plus", "", "TextView", 60, 1160, 980, 1230, false, true, 2, 40, 1140, 1040, 1460, false),
            new ResponseSegment("Get faster responses, higher limits with GPT-4o, and priority access.", "", "TextView", 60, 1240, 980, 1340, false, true, 2, 40, 1140, 1040, 1460, false),
            new ResponseSegment("Subscribe to ChatGPT Plus", "", "Button", 60, 1360, 620, 1440, true, true, 2, 40, 1140, 1040, 1460, false),
            new ResponseSegment("Ask anything", "", "TextView", 120, 1920, 700, 2020, false, false, -1, 0, 0, 0, 0, false)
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
        assertTrue(res.assistantText.contains("दृश्य 1: सुबह के सुनहरे आकाश में सूर्य की किरणें"));
        assertTrue(res.assistantText.contains("दृश्य 2: शांत आंगन में योग अभ्यास"));
        assertTrue(res.assistantText.contains("प्राकृतिक रंग और कोमल छाया।"));
        assertFalse(res.assistantText.contains("सूर्य नमस्कार वीडियो के लिए"));
        assertFalse(res.assistantText.contains("More actions"));
        assertFalse(res.assistantText.contains("Copy"));
        assertFalse(res.assistantText.contains("Share"));
        assertFalse(res.assistantText.contains("1 / 2"));
        assertFalse(res.assistantText.contains("Upgrade to ChatGPT Plus"));
        assertFalse(res.assistantText.contains("Get faster responses"));
        assertFalse(res.assistantText.contains("Subscribe"));
        assertFalse(res.assistantText.contains("Get Plus"));
    }

    @Test
    public void rejectsChromeAndUpgradeBannerOnlyScreensAsEmpty() {
        List<ResponseSegment> chromeOnly = Arrays.asList(
            new ResponseSegment("ChatGPT", "", "TextView", 120, 40, 420, 110, false, false, -1, 0, 0, 0, 0, false),
            new ResponseSegment("More actions", "", "ImageButton", 300, 860, 420, 920, true, true, 0, 0, 840, 1080, 940, true),
            new ResponseSegment("Copy", "", "Button", 60, 860, 160, 920, true, true, 0, 0, 840, 1080, 940, true),
            new ResponseSegment("Share", "", "Button", 180, 860, 280, 920, true, true, 0, 0, 840, 1080, 940, true),
            new ResponseSegment("Upgrade to ChatGPT Plus", "", "TextView", 60, 1100, 980, 1180, false, true, 1, 40, 1080, 1040, 1380, false),
            new ResponseSegment("You've reached your Free plan limit for GPT-4o.", "", "TextView", 60, 1190, 980, 1280, false, true, 1, 40, 1080, 1040, 1380, false),
            new ResponseSegment("Subscribe now", "", "Button", 60, 1300, 440, 1360, true, true, 1, 40, 1080, 1040, 1380, false)
        );

        ExtractionResult res = ChatGptResponseExtractor.extractAssistantResponse(
            chromeOnly,
            "",
            "",
            1080,
            2100,
            1880
        );

        assertEquals("", res.assistantText);
        assertEquals(0, res.keptSegments);
        assertTrue(ChatGptResponseExtractor.isOnlyUiChrome("More actions\nCopy\nShare\nUpgrade to ChatGPT Plus"));
        assertEquals(
            "",
            ChatGptResponseExtractor.extractAssistantResponseFromFlatText(
                "More actions\nCopy\nShare\nGet Plus\nSubscribe to ChatGPT Plus",
                "",
                ""
            )
        );
    }

    @Test
    public void excludesContextWindowFullAndChatLimitDetailsWhileKeepingAdjacentAssistantBubble() {
        List<ResponseSegment> segments = Arrays.asList(
            new ResponseSegment("ChatGPT", "com.openai.chatgpt:id/toolbar_title", "TextView", 120, 40, 420, 110, false, false, -1, 0, 0, 0, 0, false),
            // Container 0: User prompt bubble
            new ResponseSegment(
                "कृपया इन दृश्यों के एनीमेशन प्रॉम्प्ट दें।",
                "", "TextView", 320, 220, 1020, 320, false, true, 0, 0, 200, 1080, 340, false
            ),
            // Container 1: Real assistant bubble prose (action bar is in sibling container 2)
            new ResponseSegment(
                "दृश्य 1 एनीमेशन: कैमरे का धीमा पुश-इन शॉट, चमकती हुई सुनहरी किरणें और शांत वातावरण।",
                "", "TextView", 56, 380, 1010, 560, false, true, 1, 0, 360, 1080, 580, false
            ),
            // Container 2: Adjacent sibling action bar
            new ResponseSegment("Copy", "", "Button", 60, 600, 170, 660, true, true, 2, 0, 590, 1080, 670, true),
            new ResponseSegment("Share", "", "Button", 190, 600, 310, 660, true, true, 2, 0, 590, 1080, 670, true),
            new ResponseSegment("More actions", "", "ImageButton", 330, 600, 450, 660, true, true, 2, 0, 590, 1080, 670, true),
            // Container 3: Centered Context window full + Show chat limit details banner
            new ResponseSegment("Context window full", "", "TextView", 280, 1480, 800, 1540, false, true, 3, 120, 1460, 960, 1720, false),
            new ResponseSegment("You've reached the maximum length for this conversation.", "", "TextView", 160, 1550, 920, 1620, false, true, 3, 120, 1460, 960, 1720, false),
            new ResponseSegment("Show chat limit details", "", "Button", 260, 1630, 820, 1700, true, true, 3, 120, 1460, 960, 1720, false),
            new ResponseSegment("Ask anything", "", "TextView", 120, 1920, 700, 2020, false, false, -1, 0, 0, 0, 0, false)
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
        assertFalse(res.limitOrErrorBannerOnly);
        assertTrue(res.assistantText.contains("दृश्य 1 एनीमेशन: कैमरे का धीमा पुश-इन शॉट"));
        assertFalse(res.assistantText.contains("Context window full"));
        assertFalse(res.assistantText.contains("Show chat limit details"));
        assertFalse(res.assistantText.contains("maximum length"));
        assertFalse(res.assistantText.contains("कृपया इन दृश्यों"));
        assertFalse(res.assistantText.contains("More actions"));
    }

    @Test
    public void returnsEmptyAndFlagsLimitBannerWhenOnlyContextWindowFullScreenIsVisible() {
        List<ResponseSegment> limitOnly = Arrays.asList(
            new ResponseSegment("ChatGPT", "", "TextView", 120, 40, 420, 110, false, false, -1, 0, 0, 0, 0, false),
            new ResponseSegment("Context window full", "", "TextView", 280, 1460, 800, 1520, false, true, 0, 100, 1440, 980, 1700, false),
            new ResponseSegment("Show chat limit details", "", "Button", 260, 1560, 820, 1640, true, true, 0, 100, 1440, 980, 1700, false),
            new ResponseSegment("Start a new chat", "", "Button", 300, 1660, 780, 1720, true, true, 0, 100, 1440, 980, 1700, false)
        );

        ExtractionResult res = ChatGptResponseExtractor.extractAssistantResponse(
            limitOnly,
            "",
            "",
            1080,
            2100,
            1880
        );

        assertEquals("", res.assistantText);
        assertEquals(0, res.keptSegments);
        assertTrue(res.limitOrErrorBannerOnly);
        assertTrue(ChatGptResponseExtractor.isOnlyUiChrome("Context window full\nShow chat limit details"));
        assertEquals(
            "",
            ChatGptResponseExtractor.extractAssistantResponseFromFlatText(
                "Context window full\nShow chat limit details",
                "",
                ""
            )
        );
    }

    @Test
    public void capturesShortHindiCapitalAnswerAndNeverReturnsMoreActionsCopyOrReadAloud() {
        String submittedPrompt = "राजस्थान की राजधानी";
        List<ResponseSegment> segments = Arrays.asList(
            new ResponseSegment("ChatGPT", "com.openai.chatgpt:id/toolbar_title", "TextView", 120, 40, 420, 110, false, false, -1, 0, 0, 0, 0, false),
            new ResponseSegment(
                "राजस्थान की राजधानी क्या है?",
                "", "TextView", 340, 240, 1020, 320, false, true, 0, 0, 220, 1080, 340, false
            ),
            new ResponseSegment(
                "राजस्थान की राजधानी जयपुर है।",
                "", "TextView", 56, 380, 740, 460, false, true, 1, 0, 360, 1080, 620, false
            ),
            new ResponseSegment("Copy", "", "Button", 60, 500, 160, 560, true, true, 1, 0, 360, 1080, 620, true),
            new ResponseSegment("Read aloud", "", "Button", 180, 500, 320, 560, true, true, 1, 0, 360, 1080, 620, true),
            new ResponseSegment("More actions", "", "ImageButton", 340, 500, 460, 560, true, true, 1, 0, 360, 1080, 620, true),
            new ResponseSegment("Open more actions...", "", "ImageButton", 470, 500, 590, 560, false, true, 1, 0, 360, 1080, 620, true),
            new ResponseSegment("Ask anything", "", "TextView", 120, 1920, 700, 2020, false, false, -1, 0, 0, 0, 0, false)
        );

        ExtractionResult res = ChatGptResponseExtractor.extractAssistantResponse(
            segments,
            "",
            submittedPrompt,
            1080,
            2100,
            1880
        );

        assertEquals("राजस्थान की राजधानी जयपुर है।", res.assistantText);
        assertFalse(res.assistantText.contains("More actions"));
        assertFalse(res.assistantText.contains("Copy"));
        assertFalse(res.assistantText.contains("Read aloud"));

        // Action-toolbar-only or stray token screen must reject with empty assistantText
        ExtractionResult toolbarOnly = ChatGptResponseExtractor.extractAssistantResponse(
            Arrays.asList(
                new ResponseSegment("ChatGPT", "", "TextView", 120, 40, 420, 110, false, false),
                new ResponseSegment("Copy", "", "Button", 60, 500, 160, 560, true, true),
                new ResponseSegment("Read aloud", "", "Button", 180, 500, 320, 560, true, true),
                new ResponseSegment("More actions", "", "ImageButton", 340, 500, 460, 560, true, true)
            ),
            "",
            "",
            1080,
            2100,
            1880
        );
        assertEquals("", toolbarOnly.assistantText);
        assertEquals(0, toolbarOnly.keptSegments);
    }

    @Test
    public void capturesHindiAnswerWhenCompositeContainerAndEdgeToEdgeWrapperOrTrailingControlsAppear() {
        // Reproduces physical-device failure modes when Element #28 ("राजस्थान की राजधानी जयपुर है।")
        // is visible in Inspect (44 elements) while Capture previously returned EMPTY_RESPONSE:
        // 1) Non-scrollable edge-to-edge layout where user prompt + assistant TextView + banner share containerId=0
        // 2) Full-width TextView with left==0
        // 3) Non-clickable child TextView inside a clickable bottom pill below the action bar
        List<ResponseSegment> sharedContainerSegments = Arrays.asList(
            new ResponseSegment("ChatGPT", "com.openai.chatgpt:id/toolbar_title", "TextView", 120, 40, 420, 110, false, false, -1, 0, 0, 0, 0, false, false),
            new ResponseSegment("राजस्थान की राजधानी क्या है?", "", "TextView", 360, 260, 1020, 340, false, true, 0, 0, 0, 1080, 1880, false, false),
            new ResponseSegment("राजस्थान की राजधानी जयपुर है।", "", "android.widget.TextView", 0, 380, 1080, 460, false, true, 0, 0, 0, 1080, 1880, false, false),
            new ResponseSegment("Copy", "", "Button", 60, 500, 160, 560, true, true, 1, 0, 490, 1080, 570, true, false),
            new ResponseSegment("Read aloud", "", "Button", 180, 500, 320, 560, true, true, 1, 0, 490, 1080, 570, true, false),
            new ResponseSegment("Share", "", "Button", 340, 500, 440, 560, true, true, 1, 0, 490, 1080, 570, true, false),
            new ResponseSegment("More actions", "", "ImageButton", 460, 500, 580, 560, true, true, 1, 0, 490, 1080, 570, true, false),
            // Non-clickable label nested inside a clickable bottom suggestion/retry chip on right half
            new ResponseSegment("Try GPT-4o mini", "", "TextView", 580, 1620, 1010, 1690, false, true, 2, 540, 1600, 1040, 1710, false, true),
            // Limit banner inside same shared container below the answer
            new ResponseSegment("Context window full", "", "TextView", 280, 1740, 800, 1790, false, true, 0, 0, 0, 1080, 1880, false, false),
            new ResponseSegment("Show chat limit details", "", "Button", 260, 1800, 820, 1860, true, true, 0, 0, 0, 1080, 1880, false, false),
            new ResponseSegment("Ask anything", "", "TextView", 120, 1920, 700, 2020, false, false, -1, 0, 0, 0, 0, false, false)
        );

        ExtractionResult dashboardCapture = ChatGptResponseExtractor.extractAssistantResponse(
            sharedContainerSegments,
            "",
            "",
            1080,
            2400,
            1880
        );
        assertEquals("राजस्थान की राजधानी जयपुर है।", dashboardCapture.assistantText);
        assertFalse(dashboardCapture.userPromptOnly);
        assertFalse(dashboardCapture.pendingOnly);
        assertFalse(dashboardCapture.assistantText.contains("More actions"));
        assertFalse(dashboardCapture.assistantText.contains("Copy"));
        assertFalse(dashboardCapture.assistantText.contains("Read aloud"));
        assertFalse(dashboardCapture.assistantText.contains("Context window full"));

        // Same tree when submittedPrompt IS provided (e.g. ChatGptStepAutomation / Diagnostic prompt capture)
        ExtractionResult automationCapture = ChatGptResponseExtractor.extractAssistantResponse(
            sharedContainerSegments,
            "",
            "राजस्थान की राजधानी क्या है?",
            1080,
            2400,
            1880
        );
        assertEquals("राजस्थान की राजधानी जयपुर है।", automationCapture.assistantText);

        // Second-turn short Hindi answer after an earlier turn's action bar (lastAssistantActionContainerId = 1)
        List<ResponseSegment> secondTurnShortHindi = Arrays.asList(
            new ResponseSegment("Copy", "", "Button", 60, 200, 160, 250, true, true, 1, 0, 190, 1080, 260, true, false),
            new ResponseSegment("More actions", "", "ImageButton", 300, 200, 420, 250, true, true, 1, 0, 190, 1080, 260, true, false),
            new ResponseSegment("राजस्थान की राजधानी जयपुर है।", "", "TextView", 56, 360, 740, 430, false, true, 3, 0, 340, 1080, 450, false, false),
            new ResponseSegment("Copy", "", "Button", 60, 470, 160, 530, true, true, 4, 0, 460, 1080, 540, true, false),
            new ResponseSegment("Read aloud", "", "Button", 180, 470, 320, 530, true, true, 4, 0, 460, 1080, 540, true, false),
            new ResponseSegment("More actions", "", "ImageButton", 340, 470, 460, 530, true, true, 4, 0, 460, 1080, 540, true, false)
        );
        ExtractionResult secondTurnRes = ChatGptResponseExtractor.extractAssistantResponse(
            secondTurnShortHindi,
            "",
            "",
            1080,
            2400,
            1880
        );
        assertEquals("राजस्थान की राजधानी जयपुर है।", secondTurnRes.assistantText);

        // Verify JarvisAccessibilityService container heuristics handle edge-to-edge 1-turn Compose layouts
        assertTrue(JarvisAccessibilityService.isViewportTurnContainerCandidate(
            false, -1, 2, 2, 1080, 2400, 1080, 2400
        ));
        assertTrue(JarvisAccessibilityService.isFullListWrapperCandidate(
            false, false, false, "android.view.ViewGroup", 2, 2, 1080, 1800, 1080, 2400
        ));
    }
}
