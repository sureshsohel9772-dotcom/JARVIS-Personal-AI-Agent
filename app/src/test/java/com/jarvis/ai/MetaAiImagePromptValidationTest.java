package com.jarvis.ai;

import java.util.List;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class MetaAiImagePromptValidationTest {
    @Test
    public void rejectsGreetingAResponsePlaceholder() {
        assertTrue(MetaAiStepAutomation.isStatusPlaceholder("Greeting A response"));
    }

    @Test
    public void rejectsGeneratingAResponsePlaceholder() {
        assertTrue(MetaAiStepAutomation.isStatusPlaceholder("Generating a response"));
    }

    @Test
    public void rejectsEmptyPromptEntries() {
        assertTrue(MetaAiStepAutomation.isStatusPlaceholder(""));
        assertTrue(MetaAiStepAutomation.isStatusPlaceholder("   "));
    }

    @Test
    public void acceptsActualSceneImagePromptWithoutChangingIt() {
        String prompt = "16:9 4K infographic showing a small tea cafe, pale dotted background, navy Hindi headline, cyan accent bars.";
        assertFalse(MetaAiStepAutomation.isStatusPlaceholder(prompt));
    }

    @Test
    public void metaAiReadsOnlyParsedScenePromptArray() throws Exception {
        String prompt = "Complete Scene 2 image prompt with exact Hindi headline.";
        JSONObject artifacts = new JSONObject()
            .put("chatgptImagePrompts", new JSONArray().put("Scene 1 prompt").put(prompt))
            .put("chatgptImagePromptsRaw", "{\"prompts\":[{\"scene_number\":2,\"prompt\":\"raw JSON must not be sent\"}]}");

        List<String> saved = MetaAiStepAutomation.readSavedImagePrompts(artifacts);

        assertEquals(2, saved.size());
        assertEquals(prompt, saved.get(1));
    }

    @Test
    public void rawChatGptResponseIsNeverUsedAsMetaAiPrompt() throws Exception {
        JSONObject artifacts = new JSONObject()
            .put("chatgptImagePromptsRaw", "{\"prompts\":[{\"scene_number\":2,\"prompt\":\"wrong raw payload\"}]}");

        assertTrue(MetaAiStepAutomation.readSavedImagePrompts(artifacts).isEmpty());
    }

    @Test
    public void anyInvalidEntryBlocksTheWholeMetaAiPromptBatch() throws Exception {
        JSONObject artifacts = new JSONObject()
            .put("chatgptImagePrompts", new JSONArray().put("Valid Scene 1 prompt").put("Greeting A response"));

        assertTrue(MetaAiStepAutomation.readSavedImagePrompts(artifacts).isEmpty());
    }
}
