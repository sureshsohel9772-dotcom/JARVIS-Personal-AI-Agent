package com.jarvis.ai;

import org.junit.Test;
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
    public void acceptsActualSceneImagePromptWithoutChangingIt() {
        String prompt = "16:9 4K infographic showing a small tea cafe, pale dotted background, navy Hindi headline, cyan accent bars.";
        assertFalse(MetaAiStepAutomation.isStatusPlaceholder(prompt));
    }
}
