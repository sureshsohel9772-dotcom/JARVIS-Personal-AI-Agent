package com.jarvis.ai;

import com.jarvis.ai.ArtifactVerifier.ImageProbeResult;
import com.jarvis.ai.ArtifactVerifier.VideoProbeResult;
import com.jarvis.ai.AutomationDriver.ActionOutcome;
import com.jarvis.ai.AutomationDriver.UiElementInfo;
import com.jarvis.ai.TaskModels.StepOutcome;
import com.jarvis.ai.ProjectRepository.ProjectResult;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import static org.junit.Assert.*;

public class GoogleFlowStepAutomationTest {

    // Native Flow launch path is tested without any browser fallback.

    @Rule
    public TemporaryFolder tempFolder = new TemporaryFolder();

    @Test
    public void animationPromptTemplatesNeverConstrainGoogleFlowDuration() {
        String one = YouTubeWorkflowPlanner.buildChatGptAnimationPromptForScene("Test", 1, "Scene text");
        String all = YouTubeWorkflowPlanner.buildChatGptAnimationPrompt("Test", Arrays.asList("Scene text"));
        assertFalse(one.contains("duration_seconds"));
        assertFalse(all.contains("duration_seconds"));
        assertFalse(one.contains("Choose only 4, 6, or 8"));
        assertFalse(all.contains("Choose only 4, 6, or 8"));
        assertTrue(one.contains("duration settings must remain untouched"));
        assertTrue(all.contains("duration settings must remain untouched"));
    }

    @Test
    public void generatesOneScenePromptAndWaitsForEachVerifiedClipBeforeNextScene() throws Exception {
        ProjectRepository repo = createTwoSceneProject("flow-two-scenes");
        FakeDriver driver = new FakeDriver();
        GoogleFlowStepAutomation automation = new GoogleFlowStepAutomation(
            repo, driver, new ArtifactVerifier(new FakeMediaProbe()), 100L
        );

        StepOutcome sceneOne = automation.execute("flow-two-scenes");
        assertEquals(StepOutcome.Type.WAITING_USER, sceneOne.type);
        assertEquals("FLOW_GENERATION_STARTED", sceneOne.waitingReason);
        assertEquals(1, driver.setTextValues.size());
        assertEquals("Duration: 4 seconds.\nAnimate first scene.", driver.setTextValues.get(0));
        assertTrue(driver.clickedLabels.contains("Generate"));

        addClip(repo, "flow-two-scenes", "clips/scene_1.mp4");
        StepOutcome sceneTwo = automation.execute("flow-two-scenes");
        assertEquals(StepOutcome.Type.WAITING_USER, sceneTwo.type);
        assertEquals("FLOW_GENERATION_STARTED", sceneTwo.waitingReason);
        assertEquals(2, driver.setTextValues.size());
        assertEquals("Duration: 6 seconds.\nAnimate second scene.", driver.setTextValues.get(1));

        addClip(repo, "flow-two-scenes", "clips/scene_2.mp4");
        StepOutcome completed = automation.execute("flow-two-scenes");
        assertEquals(StepOutcome.Type.COMPLETED, completed.type);
        assertEquals(2, driver.launchAppCalls);
        assertEquals(2, driver.setTextValues.size());
    }

    @Test
    public void refusesChromeEvenIfLaunchOrForegroundInspectionReportsSuccess() throws Exception {
        ProjectRepository repo = createTwoSceneProject("flow-reject-chrome");
        FakeDriver driver = new FakeDriver();
        driver.foregroundPackage = "com.android.chrome";

        StepOutcome outcome = new GoogleFlowStepAutomation(
            repo, driver, new ArtifactVerifier(new FakeMediaProbe()), 100L
        ).execute("flow-reject-chrome");

        assertEquals(StepOutcome.Type.WAITING_USER, outcome.type);
        assertEquals("GOOGLE_FLOW_NATIVE_APP_REQUIRED", outcome.waitingReason);
        assertTrue(driver.setTextValues.isEmpty());
    }

    @Test
    public void acceptsImportedClipWithoutCheckingItsDuration() throws Exception {
        ProjectRepository repo = createTwoSceneProject("flow-bad-duration");
        addClip(repo, "flow-bad-duration", "clips/scene_1_bad_duration.mp4");
        FakeDriver driver = new FakeDriver();

        StepOutcome outcome = new GoogleFlowStepAutomation(
            repo, driver, new ArtifactVerifier(new FakeMediaProbe()), 100L
        ).execute("flow-bad-duration");

        assertEquals(StepOutcome.Type.WAITING_USER, outcome.type);
        assertEquals("FLOW_GENERATION_STARTED", outcome.waitingReason);
        assertEquals(1, driver.launchAppCalls);
        assertEquals(1, driver.setTextValues.size());
        assertEquals("Duration: 6 seconds.\nAnimate second scene.", driver.setTextValues.get(0));
    }

    @Test
    public void refusesSceneImageWithWrongSceneAssignment() throws Exception {
        ProjectRepository repo = createTwoSceneProject("flow-wrong-image");
        addClip(repo, "flow-wrong-image", "artifacts/clips/scene_0001.mp4");
        repo.updateWorkflowArtifacts("flow-wrong-image", artifacts -> {
            JSONArray images = artifacts.optJSONArray("generatedImages");
            JSONObject second = images.optJSONObject(1);
            second.put("sceneNumber", 1);
        });
        FakeDriver driver = new FakeDriver();

        StepOutcome outcome = new GoogleFlowStepAutomation(
            repo, driver, new ArtifactVerifier(new FakeMediaProbe()), 100L
        ).execute("flow-wrong-image");

        assertEquals(StepOutcome.Type.WAITING_USER, outcome.type);
        assertEquals("SCENE_IMAGE_NOT_VERIFIED", outcome.waitingReason);
        assertEquals(0, driver.launchAppCalls);
    }

    @Test
    public void refusesUnverifiedAnimationPromptPackage() throws Exception {
        ProjectRepository repo = createTwoSceneProject("flow-unverified");
        repo.updateWorkflowArtifacts("flow-unverified", artifacts -> {
            artifacts.put("chatgptAnimationPromptsVerified", false);
        });
        FakeDriver driver = new FakeDriver();

        StepOutcome outcome = new GoogleFlowStepAutomation(
            repo, driver, new ArtifactVerifier(new FakeMediaProbe()), 100L
        ).execute("flow-unverified");

        assertEquals(StepOutcome.Type.WAITING_USER, outcome.type);
        assertEquals("ANIMATION_PROMPTS_INCOMPLETE", outcome.waitingReason);
        assertEquals(0, driver.launchAppCalls);
    }

    private ProjectRepository createTwoSceneProject(String projectId) throws Exception {
        ProjectRepository repo = new ProjectRepository(tempFolder.getRoot());
        byte[] voice = "original voiceover".getBytes(StandardCharsets.UTF_8);
        ProjectResult saved = repo.saveProject(
            projectId,
            "Two scene video",
            "पहला मूल Scene।\n\nदूसरा मूल Scene।",
            "voiceover.mp3",
            "audio/mpeg",
            voice
        );
        assertTrue(saved.ok);

        ProjectResult loaded = repo.loadProject(projectId);
        List<String> scenes = YouTubeWorkflowPlanner.segmentScriptIntoScenes(
            loaded.project.originalScript
        );
        assertEquals(2, scenes.size());
        JSONObject artifacts = YouTubeWorkflowPlanner.buildWorkflowArtifactsJson(
            loaded.project, scenes
        );
        repo.saveWorkflowArtifacts(projectId, artifacts);
        repo.updateWorkflowArtifacts(projectId, current -> {
            JSONArray prompts = new JSONArray();
            prompts.put("Duration: 4 seconds.\nAnimate first scene.");
            prompts.put("Duration: 6 seconds.\nAnimate second scene.");
            current.put("chatgptAnimationPrompts", prompts);
            current.put("chatgptAnimationPromptsVerified", true);
            JSONArray images = new JSONArray();
            for (int scene = 1; scene <= 2; scene++) {
                try {
                    File image = repo.resolveArtifactFile(projectId, "artifacts/images/scene_" + scene + ".png");
                    File parent = image.getParentFile();
                    if (parent != null) parent.mkdirs();
                    Files.write(image.toPath(), ("image-bytes-" + scene).getBytes(StandardCharsets.UTF_8));
                    JSONObject entry = new JSONObject();
                    entry.put("sceneNumber", scene);
                    entry.put("relativePath", "artifacts/images/scene_" + scene + ".png");
                    entry.put("sha256", ProjectRepository.computeSha256Hex(image));
                    images.put(entry);
                } catch (Exception e) {
                    throw new IllegalStateException(e);
                }
            }
            current.put("generatedImages", images);
        });
        return repo;
    }

    private void addClip(ProjectRepository repo, String projectId, String relativePath) throws Exception {
        File file = repo.resolveArtifactFile(projectId, relativePath);
        File parent = file.getParentFile();
        if (parent != null) parent.mkdirs();
        Files.write(file.toPath(), ("video-bytes-" + relativePath).getBytes(StandardCharsets.UTF_8));
        String sha = ProjectRepository.computeSha256Hex(file);

        repo.updateWorkflowArtifacts(projectId, artifacts -> {
            JSONArray clips = artifacts.optJSONArray("generatedClips");
            if (clips == null) clips = new JSONArray();
            JSONObject clip = new JSONObject();
            clip.put("relativePath", relativePath);
            clip.put("sha256", sha);
            clips.put(clip);
            artifacts.put("generatedClips", clips);
        });
    }

    private static final class FakeMediaProbe implements ArtifactVerifier.MediaProbe {
        @Override
        public ImageProbeResult inspectImage(File file) {
            return new ImageProbeResult(true, 1920, 1080, "image/png", "test image");
        }

        @Override
        public VideoProbeResult inspectVideo(File file) {
            long duration = file.getName().contains("bad_duration")
                ? 5000L
                : (file.getName().contains("scene_1") ? 4000L : 6000L);
            return new VideoProbeResult(
                true, true, false, duration, 1920, 1080, "video/mp4", "test video"
            );
        }
    }

    private static final class FakeDriver implements AutomationDriver {
        final List<String> setTextValues = new ArrayList<>();
        final List<String> clickedLabels = new ArrayList<>();
        int launchAppCalls;
        String foregroundPackage = "com.google.android.apps.labs.whisk";

        private final List<UiElementInfo> screen = Arrays.asList(
            new UiElementInfo("flow_prompt", "EditText", "Prompt", "Enter prompt", true, true, false, true),
            new UiElementInfo("generate_button", "Button", "Generate", "", true, false, false, true),
            new UiElementInfo("videos_tab", "Button", "Videos", "", true, false, false, true)
        );

        @Override
        public boolean isAccessibilityRegistered() { return true; }

        @Override
        public boolean isAccessibilityConnected() { return true; }

        @Override
        public boolean launchApp(String targetAlias) {
            launchAppCalls++;
            return "google_flow".equals(targetAlias);
        }

        @Override
        public boolean launchUrl(String url, String targetAlias) {
            return false;
        }

        @Override
        public ActionOutcome waitForForeground(String targetAlias, long timeoutMs) {
            return ActionOutcome.inspection(
                "ok", foregroundPackage, screen
            );
        }

        @Override
        public ActionOutcome inspectScreen(String targetAlias) {
            return ActionOutcome.inspection(
                "ok", "com.google.android.apps.labs.whisk", screen
            );
        }

        @Override
        public ActionOutcome setText(
            String viewId, String contentDesc, String text, String inputText, String targetAlias
        ) {
            setTextValues.add(inputText);
            return ActionOutcome.success("ok", targetAlias);
        }

        @Override
        public ActionOutcome click(String viewId, String contentDesc, String text, String targetAlias) {
            clickedLabels.add(!contentDesc.isEmpty() ? contentDesc : text);
            return ActionOutcome.success("ok", targetAlias);
        }

        @Override
        public ActionOutcome tapAt(float x, float y, String targetAlias) {
            return ActionOutcome.success("ok", targetAlias);
        }

        @Override
        public ActionOutcome swipe(String direction, String targetAlias) {
            return ActionOutcome.success("ok", targetAlias);
        }

        @Override
        public ActionOutcome goBack(String targetAlias) {
            return ActionOutcome.success("ok", targetAlias);
        }

        @Override
        public ActionOutcome scroll(String direction, String targetAlias) {
            return ActionOutcome.success("ok", targetAlias);
        }

        @Override
        public ActionOutcome captureVisibleResponse(String targetAlias) {
            return ActionOutcome.capture("ok", targetAlias, "");
        }

        @Override
        public String getVerifiedPackage(String targetAlias) {
            return "com.google.android.apps.labs.whisk";
        }
    }
}
