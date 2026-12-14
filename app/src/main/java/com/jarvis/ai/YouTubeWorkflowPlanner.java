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

    /**
     * Builds a request for one scene only. The original scene number is retained so the
     * response can be validated and saved without batching neighbouring scenes together.
     */
    public static String buildChatGptImagePromptForScene(
        String title,
        int sceneNumber,
        String sceneScript
    ) {
        if (sceneNumber < 1 || sceneScript == null || sceneScript.trim().isEmpty()) {
            return "";
        }
        return "You are the visual prompt designer for a Hindi YouTube business-education video titled \""
            + (title != null ? title : "My YouTube Project")
            + "\". Create exactly ONE complete, detailed image-generation prompt for Scene "
            + sceneNumber + " ONLY. Do not create prompts for any other scene. Preserve the scene's meaning and all important facts; do not rewrite, shorten, merge, or invent script content. "
            + "The prompt must be independently usable in Meta AI and describe composition, view, objects, layout, lighting, and necessary Hindi on-image labels. "
            + "STYLE: 16:9 aspect ratio, 4K; very pale/white dotted background; navy-blue Hindi headline; cyan bars, underlines and arrows; hand-drawn technical infographic panels; light-blue shading. "
            + "Include people only when a technician/customer/person is genuinely required; never add filler characters. Use a distinct composition. No unrelated text or decorative filler icons. "
            + "Return ONLY valid JSON, no markdown fences or explanation, using exactly this schema: "
            + "{\"prompts\":[{\"scene_number\":" + sceneNumber
            + ",\"prompt\":\"complete multi-sentence prompt\"}]}. "
            + "IMPORTANT: the duration_seconds value 4 in this schema is only an example placeholder, NOT a default or recommendation. Replace it with 6 for a moderately complex scene or 8 only for a complex scene; choose 4 only for a simple scene. Always choose the shortest duration that comfortably covers all required reveals. "
            + "The prompts array must contain exactly one item and its scene_number must be "
            + sceneNumber + ". The prompt value must contain the FULL prompt as one JSON string.\n\n"
            + "SCENE " + sceneNumber + " — EXACT ORIGINAL HINDI SCRIPT (do not alter):\n"
            + sceneScript;
    }

    /** Builds one scene-specific animation request, with a machine-checkable duration. */
    public static String buildChatGptAnimationPromptForScene(
        String title,
        int sceneNumber,
        String sceneScript
    ) {
        if (sceneNumber < 1 || sceneScript == null || sceneScript.trim().isEmpty()) {
            return "";
        }
        return "You are the scene-specific animation prompt designer for the Hindi YouTube video titled \""
            + (title != null ? title : "My YouTube Project")
            + "\". Create exactly ONE complete animation prompt for Scene " + sceneNumber
            + " ONLY. Do not create prompts for any other scene. Match the scene's exact meaning. "
            + "Choose only 4, 6, or 8 seconds; use the shortest duration that clearly communicates the scene (4 simple, 6 moderate, 8 only complex). Never use 5, 7, or 9 seconds. "
            + "Begin on a blank screen. Reveal elements progressively in script order with small visible gaps; no icons or objects may auto-populate. "
            + "Specify second-by-second reveals, movement, camera motion, transitions, and a final whole-page left/down scroll or clear. "
            + "No human voice or background music; sound effects only. "
            + "Return ONLY valid JSON, no markdown fences or explanation, using exactly this schema: "
            + "{\"prompts\":[{\"scene_number\":" + sceneNumber
            + ",\"duration_seconds\":4,\"prompt\":\"complete animation instructions\"}]}. "
            + "The prompts array must contain exactly one item and its scene_number must be "
            + sceneNumber + ". duration_seconds must be 4, 6, or 8.\n\n"
            + "SCENE " + sceneNumber + " — EXACT ORIGINAL HINDI SCRIPT (do not alter):\n"
            + sceneScript;
    }

    public static String buildChatGptImagePrompt(String title, List<String> scenes) {
        StringBuilder sb = new StringBuilder();
        sb.append("You are the visual prompt designer for a Hindi YouTube business-education video titled \"")
            .append(title != null ? title : "My YouTube Project")
            .append("\". Create exactly ONE complete, detailed image-generation prompt for EACH numbered scene below. ")
            .append("Preserve each scene's meaning and all important facts; do not rewrite, shorten, merge, or invent script content. ")
            .append("Every prompt must be independently usable in Meta AI and describe composition, view, objects, layout, lighting, and necessary Hindi on-image labels. ")
            .append("STYLE RULES for every scene: 16:9 aspect ratio, 4K; very pale/white dotted background; navy-blue Hindi headline; cyan bars, underlines and arrows; hand-drawn technical infographic panels; light-blue shading. ")
            .append("Include people only when a technician/customer/person is genuinely required by that scene; never add filler characters. Use a distinct composition per scene. No unrelated text or decorative filler icons. ")
            .append("Return ONLY valid JSON, without markdown fences or explanation, using this schema: {\"prompts\":[{\"scene_number\":1,\"prompt\":\"complete multi-sentence prompt\"}]}. ")
            .append("The prompts array must contain one item for every scene, in order. Each prompt value must contain the FULL prompt as one JSON string, not separate lines or items.\n\n");
        for (int i = 0; i < scenes.size(); i++) {
            sb.append("SCENE ").append(i + 1).append(" — EXACT ORIGINAL HINDI SCRIPT (do not alter):\n")
                .append(scenes.get(i)).append("\n\n");
        }
        return sb.toString().trim();
    }

    public static String buildChatGptAnimationPrompt(String title, List<String> scenes) {
        StringBuilder sb = new StringBuilder();
        sb.append("You are the scene-specific animation prompt designer for the Hindi YouTube video titled \"")
            .append(title != null ? title : "My YouTube Project")
            .append("\". Create exactly ONE complete animation prompt for EACH scene below, matching its image and exact script meaning. ")
            .append("Choose only 4, 6, or 8 seconds; always use the shortest duration that clearly communicates the scene (4 simple, 6 moderate, 8 only complex). Never use 5, 7, or 9 seconds. ")
            .append("Begin on a blank screen. Reveal elements progressively in script order with small visible gaps; no icons or objects may auto-populate. ")
            .append("Specify second-by-second reveals, movement, camera motion, transitions, and a final whole-page left/down scroll or clear. ")
            .append("No human voice or background music; sound effects only. ")
            .append("Return ONLY valid JSON, without markdown fences or explanation, using this schema: {\"prompts\":[{\"scene_number\":1,\"duration_seconds\":4,\"prompt\":\"complete animation instructions\"}]}. ")
            .append("The prompts array must contain one item for every scene, in order. Each prompt value must contain the FULL animation prompt as one JSON string.\n\n");
        for (int i = 0; i < scenes.size(); i++) {
            sb.append("SCENE ").append(i + 1).append(" — EXACT ORIGINAL HINDI SCRIPT (do not alter):\n")
                .append(scenes.get(i)).append("\n\n");
        }
        return sb.toString().trim();
    }
}
