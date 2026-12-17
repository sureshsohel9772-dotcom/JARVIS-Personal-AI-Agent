package com.jarvis.ai;

import java.util.List;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/** Ensures a full multi-line scene prompt is never split into separate prompt items. */
public class ChatGptPromptParserTest {

    @Test
    public void parsesJsonAsOneCompletePromptPerScene() {
        String response = "{\"prompts\":["
            + "{\"scene_number\":1,\"prompt\":\"16:9 4K infographic.\\nNavy Hindi headline.\\nCyan arrows and panels.\"},"
            + "{\"scene_number\":2,\"prompt\":\"Pale dotted background.\\nA detailed technical diagram.\\nLight-blue shading.\"}"
            + "]}";

        List<String> prompts = ChatGptStepAutomation.parsePromptList(response);

        assertEquals(2, prompts.size());
        assertTrue(prompts.get(0).contains("Navy Hindi headline."));
        assertTrue(prompts.get(0).contains("Cyan arrows and panels."));
        assertTrue(prompts.get(1).contains("A detailed technical diagram."));
    }

    @Test
    public void acceptsExactlyOneMatchingScenePrompt() {
        String response = "{\"prompts\":[{\"scene_number\":3,\"prompt\":\"Complete Scene 3 image prompt.\"}]}";
        assertEquals(
            "Complete Scene 3 image prompt.",
            ChatGptStepAutomation.parseSingleScenePrompt(response, 3, false)
        );
    }

    @Test
    public void rejectsMultipleOrMismatchedScenePrompts() {
        String twoScenes = "{\"prompts\":["
            + "{\"scene_number\":1,\"prompt\":\"First prompt.\"},"
            + "{\"scene_number\":2,\"prompt\":\"Second prompt.\"}]}";
        String wrongScene = "{\"prompts\":[{\"scene_number\":2,\"prompt\":\"Wrong scene.\"}]}";
        assertEquals("", ChatGptStepAutomation.parseSingleScenePrompt(twoScenes, 1, false));
        assertEquals("", ChatGptStepAutomation.parseSingleScenePrompt(wrongScene, 1, false));
    }

    @Test
    public void repairsLiteralNewlinesInsidePromptJsonString() {
        String response = "{\"prompts\":[{\"scene_number\":1,"
            + "\"prompt\":\"A detailed infographic.\n"
            + "Navy Hindi headline and cyan arrows.\"}]}";
        String parsed = ChatGptStepAutomation.parseSingleScenePrompt(response, 1, false);
        assertTrue(parsed.contains("A detailed infographic."));
        assertTrue(parsed.contains("Navy Hindi headline and cyan arrows."));
    }

    @Test
    public void rejectsTransientStatusTextAsAnImagePrompt() {
        assertEquals("", ChatGptStepAutomation.parseSingleScenePrompt(
            "Greeting A response", 2, false
        ));
        assertEquals("", ChatGptStepAutomation.parseSingleScenePrompt(
            "Creating a response", 2, false
        ));
        assertEquals("", ChatGptStepAutomation.parseSingleScenePrompt(
            "Generating a response", 2, false
        ));
    }

    @Test
    public void animationSceneRequiresAllowedDuration() {
        String valid = "{\"prompts\":[{\"scene_number\":4,\"duration_seconds\":6,\"prompt\":\"Animate Scene 4.\"}]}";
        String invalid = "{\"prompts\":[{\"scene_number\":4,\"duration_seconds\":5,\"prompt\":\"Animate Scene 4.\"}]}";
        assertTrue(ChatGptStepAutomation.parseSingleScenePrompt(valid, 4, true)
            .startsWith("Duration: 6 seconds."));
        assertEquals("", ChatGptStepAutomation.parseSingleScenePrompt(invalid, 4, true));
    }

    @Test
    public void keepsLegacyMultilinePromptTogetherWhenNoSceneHeadingsExist() {
        String response = "Create a detailed 16:9 infographic.\n"
            + "Use a navy Hindi headline.\n"
            + "Add cyan arrows and light-blue shading.";

        List<String> prompts = ChatGptStepAutomation.parsePromptList(response);

        assertEquals(1, prompts.size());
        assertTrue(prompts.get(0).contains("Use a navy Hindi headline."));
        assertTrue(prompts.get(0).contains("Add cyan arrows and light-blue shading."));
    }

    @Test
    public void splitsLegacyResponseOnlyAtExplicitSceneHeadings() {
        String response = "Scene 1 — Image Prompt\n"
            + "Detailed first scene composition.\n"
            + "Navy Hindi title and cyan arrows.\n\n"
            + "Scene 2 — Image Prompt\n"
            + "Detailed second scene composition.\n"
            + "Pale dotted background and technical panels.";

        List<String> prompts = ChatGptStepAutomation.parsePromptList(response);

        assertEquals(2, prompts.size());
        assertTrue(prompts.get(0).contains("Navy Hindi title and cyan arrows."));
        assertTrue(prompts.get(1).contains("Pale dotted background and technical panels."));
    }

    @Test
    public void acceptsSceneOneAnimationJsonSurroundedByCaptureTextAndCodeFence() {
        String response = "Captured ChatGPT response:\n"
            + "{\"prompts\":[{\"scene_number\":1,\"duration_seconds\":4,"
            + "\"prompt\":\"Blank screen, then reveal दोस्तों, and clear the page.\"}]}\n"
            + "Response complete.";
        String parsed = ChatGptStepAutomation.parseSingleScenePrompt(response, 1, true);
        assertTrue(parsed.startsWith("Duration: 4 seconds."));
        assertTrue(parsed.contains("दोस्तों,"));
    }

    @Test
    public void ignoresUnrelatedBracesBeforeValidAnimationJson() {
        String response = "UI metadata {not-json}\n"
            + "{\"prompts\":[{\"scene_number\":1,\"duration_seconds\":8,"
            + "\"prompt\":\"Animate the exact scene.\"}]}";
        assertTrue(ChatGptStepAutomation.parseSingleScenePrompt(response, 1, true)
            .startsWith("Duration: 8 seconds."));
    }

    @Test
    public void normalizesMarkdownFencedJsonAndAssignsDefaultDurationWhenMissing() throws Exception {
        String fenced = "Sure, here is the prompt:\n"
            + "```json\n"
            + "{\n"
            + "  \"prompts\": [\n"
            + "    {\n"
            + "      \"scene_number\": 1,\n"
            + "      \"prompt\": \"Clean 16:9 infographic with glowing neural nodes.\"\n"
            + "    }\n"
            + "  ]\n"
            + "}\n"
            + "```\n"
            + "Hope this helps!";

        ChatGptPromptNormalizer.NormalizationResult imageRes =
            ChatGptPromptNormalizer.normalizeSingleScene(fenced, 1, false);
        assertTrue(imageRes.ok);
        assertEquals(1, imageRes.sceneNumber);
        assertEquals(4, imageRes.durationSeconds);
        assertEquals("Clean 16:9 infographic with glowing neural nodes.", imageRes.stepPromptValue);
        assertEquals(
            "{\"prompts\":[{\"scene_number\":1,\"duration_seconds\":4,"
                + "\"prompt\":\"Clean 16:9 infographic with glowing neural nodes.\"}]}",
            imageRes.normalizedJson
        );

        ChatGptPromptNormalizer.NormalizationResult animRes =
            ChatGptPromptNormalizer.normalizeSingleScene(fenced, 1, true);
        assertTrue(animRes.ok);
        assertEquals(4, animRes.durationSeconds);
        assertEquals(
            "Duration: 4 seconds.\nClean 16:9 infographic with glowing neural nodes.",
            animRes.stepPromptValue
        );
        assertEquals(imageRes.normalizedJson, animRes.normalizedJson);
    }

    @Test
    public void repairsTrailingCommasAndSmartQuotesButRejectsBrokenJson() {
        String repairable = "```JSON\n"
            + "{\"prompts\":[{\"scene_number\":2,\"prompt\":\u201CCinematic dark gradient horizon.\u201D,},],}\n"
            + "```";
        ChatGptPromptNormalizer.NormalizationResult repaired =
            ChatGptPromptNormalizer.normalizeSingleScene(repairable, 2, true);
        assertTrue(repaired.ok);
        assertEquals(2, repaired.sceneNumber);
        assertEquals(4, repaired.durationSeconds);
        assertTrue(repaired.stepPromptValue.startsWith("Duration: 4 seconds.\nCinematic dark gradient horizon."));

        String brokenJson = "```json\n"
            + "{\"prompts\":[{\"scene_number\":1,\"prompt\":\"Cut off mid sentence\n"
            + "```";
        ChatGptPromptNormalizer.NormalizationResult broken =
            ChatGptPromptNormalizer.normalizeSingleScene(brokenJson, 1, false);
        assertEquals(false, broken.ok);
        assertEquals(ChatGptPromptNormalizer.FailureCode.MALFORMED_JSON, broken.failureCode);
    }

    @Test
    public void reportsExplicitFailureCodesForMultipleItemsAndSceneMismatch() {
        String multiple = "{\"prompts\":["
            + "{\"scene_number\":1,\"prompt\":\"Prompt one.\"},"
            + "{\"scene_number\":2,\"prompt\":\"Prompt two.\"}]}";
        ChatGptPromptNormalizer.NormalizationResult multiRes =
            ChatGptPromptNormalizer.normalizeSingleScene(multiple, 1, false);
        assertEquals(false, multiRes.ok);
        assertEquals(ChatGptPromptNormalizer.FailureCode.MULTIPLE_PROMPT_ITEMS, multiRes.failureCode);

        String mismatch = "{\"prompts\":[{\"scene_number\":3,\"duration_seconds\":4,\"prompt\":\"Wrong scene.\"}]}";
        ChatGptPromptNormalizer.NormalizationResult mismatchRes =
            ChatGptPromptNormalizer.normalizeSingleScene(mismatch, 2, true);
        assertEquals(false, mismatchRes.ok);
        assertEquals(ChatGptPromptNormalizer.FailureCode.SCENE_NUMBER_MISMATCH, mismatchRes.failureCode);
    }
}
