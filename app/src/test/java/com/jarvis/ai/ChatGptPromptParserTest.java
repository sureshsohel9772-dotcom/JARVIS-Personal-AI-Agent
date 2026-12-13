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
    public void rejectsJsonPromptsWithOutOfOrderSceneNumbers() {
        String response = "{\"prompts\":["
            + "{\"scene_number\":2,\"prompt\":\"Second scene prompt is complete.\"},"
            + "{\"scene_number\":1,\"prompt\":\"First scene prompt is complete.\"}"
            + "]}";

        List<String> prompts = ChatGptStepAutomation.parsePromptList(response);

        assertTrue(prompts.isEmpty());
    }

    @Test
    public void rejectsJsonItemsWithoutACompletePrompt() {
        String response = "{\"prompts\":["
            + "{\"scene_number\":1,\"prompt\":\"First scene prompt is complete.\"},"
            + "{\"scene_number\":2,\"prompt\":\"\"}"
            + "]}";

        List<String> prompts = ChatGptStepAutomation.parsePromptList(response);

        assertTrue(prompts.isEmpty());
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
}
