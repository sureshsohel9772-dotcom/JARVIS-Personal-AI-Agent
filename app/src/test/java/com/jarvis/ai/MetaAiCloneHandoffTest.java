package com.jarvis.ai;

import static org.junit.Assert.*;
import java.io.ByteArrayInputStream;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Collections;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class MetaAiCloneHandoffTest {
    @Rule public TemporaryFolder temp = new TemporaryFolder();

    @Test public void quotaIsNotConfusedWithMissingDownloadControl() {
        assertTrue(MetaAiSourcePolicy.isQuotaMessage("Upgrade to create more images"));
        assertTrue(MetaAiSourcePolicy.isQuotaMessage("You reached your limit. Get Meta One Premium for more media with AI or wait until tomorrow."));
        assertTrue(MetaAiSourcePolicy.isQuotaMessage("इस बार image नहीं बन पाई — media generation की limit खत्म हो गई है।"));
        assertFalse(MetaAiSourcePolicy.isQuotaMessage("Download"));
        assertFalse(MetaAiSourcePolicy.isQuotaMessage("Make an infographic about a spending limit"));
        assertFalse(MetaAiSourcePolicy.isQuotaExhausted(Collections.singletonList(
            new AutomationDriver.UiElementInfo("draft","EditText","","Upgrade to create more images",true,true,false,true))));
        assertTrue(MetaAiSourcePolicy.isQuotaExhausted(Collections.singletonList(
            new AutomationDriver.UiElementInfo("quota","TextView","","Upgrade to create more images",false,false,false,true))));
    }

    @Test public void cloneHandoffResumesScene110WithoutChangingCompletedAssets() throws Exception {
        ProjectRepository repository = new ProjectRepository(temp.getRoot());
        String project = "clone_handoff";
        assertTrue(repository.saveProject(project, "test", "Original Hindi script",
            "voice.mp3", "audio/mpeg", "original voice".getBytes(StandardCharsets.UTF_8)).ok);
        JSONArray prompts = new JSONArray();
        JSONArray images = new JSONArray();
        for (int i = 1; i <= 133; i++) {
            prompts.put("Create a clean text-free landscape 16:9 infographic about a diary, scene " + i);
            if (i <= 109) {
                byte[] bytes = ("verified-image-" + i).getBytes(StandardCharsets.UTF_8);
                File file = repository.saveArtifactFromStream(project, "images", "scene_" + i + ".png",
                    new ByteArrayInputStream(bytes));
                images.put(new JSONObject().put("sceneNumber", i).put("filePath", file.getAbsolutePath())
                    .put("sha256", ProjectRepository.computeSha256Hex(file)));
            }
        }
        String imagesBefore = images.toString();
        String promptsBefore = prompts.toString();
        assertTrue(repository.saveWorkflowArtifacts(project, new JSONObject()
            .put("chatgptImagePrompts", prompts)
            .put("generatedImages", images)
            .put("metaAiNextPromptIndex", 109)
            .put("metaAiPendingPromptIndex", 109)
            .put("metaAiPendingPromptText", prompts.getString(109))
            .put("metaAiPendingDownload", new JSONObject().put("sceneNumber", 110))
            .put("metaAiScenes", new JSONArray().put(new JSONObject().put("sceneNumber",109).put("checkpoint","IMAGE_VERIFIED")))));
        ArtifactVerifier verifier = new ArtifactVerifier(new ArtifactVerifier.MediaProbe() {
            public ArtifactVerifier.ImageProbeResult inspectImage(File file) {
                return new ArtifactVerifier.ImageProbeResult(true, 1920, 1080, "image/png", "ok");
            }
            public ArtifactVerifier.VideoProbeResult inspectVideo(File file) {
                return new ArtifactVerifier.VideoProbeResult(false,false,false,0,0,0,"","not needed");
            }
        });
        MetaAiStepAutomation.ClonePrompt result = MetaAiStepAutomation.prepareClonePrompt(repository, verifier, project);
        assertTrue(result.error, result.ok());
        assertEquals(110, result.scene);
        assertEquals(133, result.total);
        assertEquals(prompts.getString(109), result.prompt);
        JSONObject after = repository.loadWorkflowArtifacts(project);
        assertTrue(MetaAiSourcePolicy.isClone(after));
        assertEquals(109, after.optInt("metaAiNextPromptIndex"));
        assertFalse(after.has("metaAiPendingDownload"));
        assertFalse(after.has("metaAiPendingPromptIndex"));
        assertEquals(imagesBefore, after.getJSONArray("generatedImages").toString());
        assertEquals(promptsBefore, after.getJSONArray("chatgptImagePrompts").toString());
        assertEquals("IMAGE_VERIFIED", after.getJSONArray("metaAiScenes").getJSONObject(0).getString("checkpoint"));
        // Repeated copy is idempotent; only verified imports advance the cursor.
        assertEquals(110, MetaAiStepAutomation.prepareClonePrompt(repository, verifier, project).scene);
    }
}
