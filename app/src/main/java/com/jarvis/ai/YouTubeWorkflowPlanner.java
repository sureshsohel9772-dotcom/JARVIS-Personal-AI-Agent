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
            artifacts.put("sample4ProductionProfile", Sample4StyleProfile.toMetadataJson());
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
            + "The prompt must be independently usable in Meta AI and describe composition, view, objects, layout and lighting. JARVIS renders all exact Hindi labels and numeric values natively after generation. Meta AI must produce TEXT-FREE artwork: absolutely no letters, words, numerals, signage, captions, watermarks, or pseudo-writing. "
            + "STYLE: 16:9 aspect ratio, 4K; pure flat white background without dots, texture, grid, shadows, or gradient (JARVIS adds very few tiny, extremely faint, widely spaced dots and the navy-blue Hindi headline itself); minimal navy thin-line hand-drawn technical infographic illustrations, restrained cyan and light-blue shading, generous whitespace, no photorealism or boxed panels. "
            + artworkLayout(sceneScript)
            + "Include people only when a technician/customer/person is genuinely required; never add filler characters. Use a distinct composition. No unrelated text or decorative filler icons. "
            + "Return ONLY valid JSON, no markdown fences or explanation, using exactly this schema: "
            + "{\"prompts\":[{\"scene_number\":" + sceneNumber
            + ",\"prompt\":\"complete multi-sentence prompt\"}]}. "
            + "The prompts array must contain exactly one item and its scene_number must be "
            + sceneNumber + ". The prompt value must contain the FULL prompt as one JSON string.\n\n"
            + "SCENE " + sceneNumber + " — EXACT ORIGINAL HINDI SCRIPT (do not alter):\n"
            + sceneScript;
    }

    /** Builds one scene-specific animation request without controlling Flow duration settings. */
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
            + "Do not specify, request, or constrain clip duration; Google Flow duration settings must remain untouched. "
            + "APPROVED SAMPLE 4 STYLE: Begin on a blank clean pale/white dotted canvas. Reveal elements progressively in script order with natural visible gaps; no icons or objects may auto-populate. Reveal the attached image's unchanged complete text/number patches if present, not individual letters. For text-free artwork never invent letters or numbers; JARVIS supplies exact native Hindi labels. Keep the same original white background, tiny faint sparse dots and spacing absolutely fixed; never add dots, denser grids, stippling or grain. "
            + "Keep motion disciplined and smooth: NO unnecessary zooming, shaking, flashing, or random transitions. Specify second-by-second reveals, movement, smooth transitions, and a final complete whole-page scroll-off transition (left or up) after every reveal animation finishes. "
            + "Animate only the exact attached infographic pixels in 16:9 landscape. Preserve every Hindi glyph, spelling, number, punctuation and visual layout without retyping or redraw; reveal original elements with masks, wipes or opacity. No human voice or NO background music; subtle synchronized sound effects only (soft pop, click, whoosh, swipe at 15% relative volume). No synthetic voice, narration, dialogue, singing or lip movement; non-vocal effects only. "
            + "Return ONLY valid JSON, no markdown fences or explanation, using exactly this schema: "
            + "{\"prompts\":[{\"scene_number\":" + sceneNumber
            + ",\"prompt\":\"complete animation instructions\"}]}. "
            + "The prompts array must contain exactly one item and its scene_number must be "
            + sceneNumber + ".\n\n"
            + "SCENE " + sceneNumber + " — EXACT ORIGINAL HINDI SCRIPT (do not alter):\n"
            + sceneScript;
    }

    private static String artworkLayout(String script) {
        List<String> groups=Sample4PagePlan.groups(script);
        if (Sample4PagePlan.textOnly(script)) return "Very short spoken introduction: use a single minimal, relevant line-art motif centered on white, with absolutely no text. JARVIS will draw the headline. ";
        StringBuilder b=new StringBuilder("Arrange exactly ").append(groups.size())
            .append(" separate illustration groups, left to right, in equal-width columns. Keep all illustrations fully inside the middle 10%-81% vertical region with generous margins and blank gutters; do not draw text, column dividers or arrows. The following phrases ONLY describe the visual meaning; NEVER render them as text: ");
        for(int i=0;i<groups.size();i++) b.append("Group ").append(i+1).append(": ").append(groups.get(i)).append("; ");
        return b.toString();
    }

    public static String buildChatGptImagePrompt(String title, List<String> scenes) {
        StringBuilder sb = new StringBuilder();
        sb.append("You are the visual prompt designer for a Hindi YouTube business-education video titled \"")
            .append(title != null ? title : "My YouTube Project")
            .append("\". Create exactly ONE complete, detailed image-generation prompt for EACH numbered scene below. ")
            .append("Preserve each scene's meaning and all important facts; do not rewrite, shorten, merge, or invent script content. ")
            .append("Every prompt must be independently usable in Meta AI and describe composition, view, objects, layout and lighting. JARVIS renders all exact Hindi labels and numeric values natively after generation. Meta AI must produce TEXT-FREE artwork: absolutely no letters, words, numerals, signage, captions, watermarks, or pseudo-writing. ")
            .append("STYLE RULES for every scene: 16:9 aspect ratio, 4K; pure flat white background without dots, texture, grid, shadows, or gradient (JARVIS adds very few tiny, extremely faint, widely spaced dots and the navy-blue Hindi headline itself); minimal navy thin-line hand-drawn technical infographic illustrations, restrained cyan and light-blue shading, generous whitespace, no photorealism or boxed panels. ")
            .append("Include people only when a technician/customer/person is genuinely required by that scene; never add filler characters. Use a distinct composition per scene. No unrelated text or decorative filler icons. ")
            .append("Return ONLY valid JSON, without markdown fences or explanation, using this schema: {\"prompts\":[{\"scene_number\":1,\"prompt\":\"complete multi-sentence prompt\"}]}. ")
            .append("The prompts array must contain one item for every scene, in order. Each prompt value must contain the FULL prompt as one JSON string, not separate lines or items.\n\n");
        for (int i = 0; i < scenes.size(); i++) {
            sb.append("SCENE ").append(i + 1).append(" — EXACT ORIGINAL HINDI SCRIPT (do not alter):\n")
                .append(scenes.get(i)).append("\n").append(artworkLayout(scenes.get(i))).append("\n\n");
        }
        return sb.toString().trim();
    }

    public static String buildChatGptAnimationPrompt(String title, List<String> scenes) {
        StringBuilder sb = new StringBuilder();
        sb.append("You are the scene-specific animation prompt designer for the Hindi YouTube video titled \"")
            .append(title != null ? title : "My YouTube Project")
            .append("\". Create exactly ONE complete animation prompt for EACH scene below, matching its image and exact script meaning. ")
            .append("Do not specify, request, or constrain clip duration; Google Flow duration settings must remain untouched. ")
            .append("APPROVED SAMPLE 4 STYLE: Begin on a blank clean pale/white dotted canvas. Reveal elements progressively in script order with natural visible gaps; no icons or objects may auto-populate. Reveal the attached image's unchanged complete text/number patches if present, not individual letters. For text-free artwork never invent letters or numbers; JARVIS supplies exact native Hindi labels. Keep the same original white background, tiny faint sparse dots and spacing absolutely fixed; never add dots, denser grids, stippling or grain. ")
            .append("Keep motion disciplined and smooth: NO unnecessary zooming, shaking, flashing, or random transitions. Specify second-by-second reveals, movement, smooth transitions, and a final complete whole-page scroll-off transition (left or up) after every reveal animation finishes. ")
            .append("Animate only the exact attached infographic pixels in 16:9 landscape. Preserve every Hindi glyph, spelling, number, punctuation and visual layout without retyping or redraw; reveal original elements with masks, wipes or opacity. No human voice or NO background music; subtle synchronized sound effects only (soft pop, click, whoosh, swipe at 15% relative volume). No synthetic voice, narration, dialogue, singing or lip movement; non-vocal effects only. ")
            .append("Return ONLY valid JSON, without markdown fences or explanation, using this schema: {\"prompts\":[{\"scene_number\":1,\"prompt\":\"complete animation instructions\"}]}. ")
            .append("The prompts array must contain one item for every scene, in order. Each prompt value must contain the FULL animation prompt as one JSON string.\n\n");
        for (int i = 0; i < scenes.size(); i++) {
            sb.append("SCENE ").append(i + 1).append(" — EXACT ORIGINAL HINDI SCRIPT (do not alter):\n")
                .append(scenes.get(i)).append("\n\n");
        }
        return sb.toString().trim();
    }
}

