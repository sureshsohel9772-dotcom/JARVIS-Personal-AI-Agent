package com.jarvis.ai;

import com.jarvis.ai.TaskModels.ProductionStepType;
import com.jarvis.ai.TaskModels.StepStatus;
import com.jarvis.ai.TaskModels.TaskStepRecord;
import java.util.ArrayList;
import java.util.List;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * Builds the ordered 9-step YouTube Production Workflow and segments the user's Hindi script
 * into structured scenes without modifying or replacing the user's original script or voice-over.
 */
public final class YouTubeWorkflowPlanner {

    private static final int DEFAULT_MAX_RETRIES = 2;

    private YouTubeWorkflowPlanner() {
    }

    public static List<TaskStepRecord> createYouTubeProductionSteps() {
        ProductionStepType[] ordered = ProductionStepType.values();
        List<TaskStepRecord> steps = new ArrayList<>(ordered.length);
        for (int i = 0; i < ordered.length; i++) {
            ProductionStepType type = ordered[i];
            steps.add(new TaskStepRecord(
                i,
                type.name(),
                type.displayName,
                type.requiresUserConfirmation,
                type.targetApp,
                StepStatus.PENDING,
                "",
                0,
                DEFAULT_MAX_RETRIES,
                0L,
                0L
            ));
        }
        return steps;
    }

    /**
     * Segments the user's original script into non-empty scene units for prompt preparation.
     * Does not alter, rewrite, or discard the original script stored in ProjectRepository.
     */
    public static List<String> segmentScriptIntoScenes(String originalScript) {
        List<String> scenes = new ArrayList<>();
        if (originalScript == null || originalScript.trim().isEmpty()) {
            return scenes;
        }
        String normalized = originalScript.replace("\r\n", "\n").trim();
        String[] paragraphs = normalized.split("\\n+");
        for (String paragraph : paragraphs) {
            String p = paragraph.trim();
            if (p.isEmpty()) {
                continue;
            }
            if (p.length() <= 220) {
                scenes.add(p);
            } else {
                String[] sentences = p.split("(?<=[।.!?])\\s+");
                StringBuilder chunk = new StringBuilder();
                for (String sentence : sentences) {
                    String s = sentence.trim();
                    if (s.isEmpty()) {
                        continue;
                    }
                    if (chunk.length() > 0 && chunk.length() + s.length() + 1 > 220) {
                        scenes.add(chunk.toString().trim());
                        chunk.setLength(0);
                    }
                    if (chunk.length() > 0) {
                        chunk.append(' ');
                    }
                    chunk.append(s);
                }
                if (chunk.length() > 0) {
                    scenes.add(chunk.toString().trim());
                }
            }
        }
        return scenes;
    }

    public static JSONObject buildWorkflowArtifactsJson(
        ProjectRepository.YouTubeProject project,
        List<String> scenes
    ) {
        JSONObject artifacts = new JSONObject();
        try {
            artifacts.put("projectId", project.projectId);
            artifacts.put("title", project.title);
            artifacts.put("voiceOverSha256", project.voiceOverSha256);
            artifacts.put("sceneCount", scenes.size());

            JSONArray sceneArr = new JSONArray();
            for (int i = 0; i < scenes.size(); i++) {
                JSONObject sceneObj = new JSONObject();
                sceneObj.put("sceneNumber", i + 1);
                sceneObj.put("scriptExcerpt", scenes.get(i));
                sceneArr.put(sceneObj);
            }
            artifacts.put("scenes", sceneArr);
            artifacts.put("imagePromptTemplate", buildChatGptImagePrompt(project.title, scenes));
            artifacts.put("animationPromptTemplate", buildChatGptAnimationPrompt(project.title, scenes));
        } catch (JSONException ignored) {
        }
        return artifacts;
    }

    public static String buildChatGptImagePrompt(String title, List<String> scenes) {
        StringBuilder sb = new StringBuilder();
        sb.append("Create 16:9 4K clean professional infographic image prompts for each scene of \"")
            .append(title != null ? title : "My YouTube Project")
            .append("\". Keep distinct composition per scene and no unnecessary characters.\n\n");
        for (int i = 0; i < scenes.size(); i++) {
            sb.append("Scene ").append(i + 1).append(": ").append(scenes.get(i)).append('\n');
        }
        return sb.toString().trim();
    }

    public static String buildChatGptAnimationPrompt(String title, List<String> scenes) {
        StringBuilder sb = new StringBuilder();
        sb.append("Create progressive reveal animation prompts (4s/6s/8s durations, sound effects only, no human voice, no background music) for \"")
            .append(title != null ? title : "My YouTube Project")
            .append("\".\n\n");
        for (int i = 0; i < scenes.size(); i++) {
            sb.append("Scene ").append(i + 1).append(": ").append(scenes.get(i)).append('\n');
        }
        return sb.toString().trim();
    }
}
