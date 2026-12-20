package com.jarvis.ai;

import com.jarvis.ai.AutomationDriver.UiElementInfo;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TimeZone;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * Per-scene Google Flow execution tracking, non-sensitive diagnostic logs,
 * prompt/image cross-verification references, and Flow automation summary report builder.
 */
public final class GoogleFlowSceneModels {

    public static final int MAX_DIAGNOSTIC_LOGS = 40;
    private static final int MAX_RETRY_HISTORY_PER_SCENE = 15;

    public enum SceneState {
        PENDING,
        VALIDATING_IMAGE,
        PREPARING_FLOW,
        SELECTING_IMAGE,
        ENTERING_PROMPT,
        GENERATING,
        WAITING_FOR_COMPLETION,
        DOWNLOADING,
        VERIFYING_VIDEO,
        COMPLETED,
        FAILED,
        WAITING_USER,
        SKIPPED
    }

    private GoogleFlowSceneModels() {
    }

    public static SceneState parseState(String raw) {
        if (raw == null || raw.trim().isEmpty()) {
            return SceneState.PENDING;
        }
        try {
            return SceneState.valueOf(raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ignored) {
            return SceneState.PENDING;
        }
    }

    /**
     * Ensures workflow_artifacts contains an up-to-date, scene-indexed googleFlowScenes array
     * reflecting persisted verified clips, source images, and cross-referenced script/prompt digests.
     * Never writes private script text or voice-over content into diagnostic metadata.
     */
    public static List<JSONObject> reconcileScenes(
        JSONObject artifacts,
        List<String> animationPrompts,
        JSONArray images,
        JSONArray clips
    ) {
        int count = animationPrompts != null ? animationPrompts.size() : 0;
        JSONArray scriptScenes = artifacts != null ? artifacts.optJSONArray("scenes") : null;
        JSONArray imagePrompts = artifacts != null ? artifacts.optJSONArray("chatgptImagePrompts") : null;
        JSONArray existing = artifacts != null ? artifacts.optJSONArray("googleFlowScenes") : null;

        Map<Integer, JSONObject> existingByScene = new HashMap<>();
        if (existing != null) {
            for (int i = 0; i < existing.length(); i++) {
                JSONObject item = existing.optJSONObject(i);
                if (item != null && item.optInt("sceneNumber", 0) > 0) {
                    existingByScene.put(item.optInt("sceneNumber"), item);
                }
            }
        }

        Map<Integer, JSONObject> clipsByScene = new HashMap<>();
        if (clips != null) {
            for (int i = 0; i < clips.length(); i++) {
                JSONObject clip = clips.optJSONObject(i);
                if (clip == null) {
                    continue;
                }
                int sn = clip.optInt("sceneNumber", i + 1);
                if (sn > 0) {
                    clipsByScene.put(sn, clip);
                }
            }
        }

        Map<Integer, JSONObject> imagesByScene = new HashMap<>();
        if (images != null) {
            for (int i = 0; i < images.length(); i++) {
                JSONObject img = images.optJSONObject(i);
                if (img == null) {
                    continue;
                }
                int sn = img.optInt("sceneNumber", i + 1);
                if (sn > 0) {
                    imagesByScene.put(sn, img);
                }
            }
        }

        List<JSONObject> result = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            int sceneNumber = i + 1;
            JSONObject prior = existingByScene.get(sceneNumber);
            JSONObject row = cloneJsonObject(prior);
            try {
                row.put("sceneNumber", sceneNumber);

                // Cross-verification references (digests only, never raw script copy in logs)
                JSONObject scriptObj = scriptScenes != null ? scriptScenes.optJSONObject(i) : null;
                String scriptText = scriptObj != null ? scriptObj.optString("text", "") : "";
                row.put(
                    "scriptExcerptRef",
                    scriptText.isEmpty()
                        ? "missing"
                        : ("scene_" + sceneNumber + ":sha=" + shortSha(scriptText) + ":len=" + scriptText.length())
                );

                String imgPrompt = imagePrompts != null ? imagePrompts.optString(i, "") : "";
                row.put(
                    "imagePromptRef",
                    imgPrompt.trim().isEmpty()
                        ? "missing"
                        : ("sha=" + shortSha(imgPrompt))
                );

                String animPrompt = animationPrompts.get(i);
                row.put(
                    "animationPromptRef",
                    animPrompt == null || animPrompt.trim().isEmpty()
                        ? "missing"
                        : ("sha=" + shortSha(animPrompt))
                );

                JSONObject imgEntry = imagesByScene.get(sceneNumber);
                if (imgEntry != null) {
                    String imgPath = imgEntry.optString("relativePath", imgEntry.optString("filePath", ""));
                    String imgSha = imgEntry.optString("sha256", "");
                    row.put("verifiedImageRef", imgPath + (imgSha.isEmpty() ? "" : ("#sha=" + shortHex(imgSha))));
                } else if (!row.has("verifiedImageRef")) {
                    row.put("verifiedImageRef", "");
                }

                JSONObject clip = clipsByScene.get(sceneNumber);
                SceneState currentState = parseState(row.optString("state", "PENDING"));
                if (clip != null) {
                    row.put("state", SceneState.COMPLETED.name());
                    row.put("downloadedClipPath", clip.optString("relativePath", clip.optString("filePath", "")));
                    row.put("downloadedClipSizeBytes", clip.optLong("sizeBytes", 0L));
                    row.put("downloadedClipTimestampMs", clip.optLong("verifiedAtMs", System.currentTimeMillis()));
                    row.put("downloadedClipSha256", clip.optString("sha256", ""));
                    row.put("lastErrorCode", "");
                    row.put("lastErrorDetail", "");
                } else if (currentState == SceneState.COMPLETED) {
                    // Clip disappeared from verified list; demote back to PENDING.
                    row.put("state", SceneState.PENDING.name());
                } else {
                    row.put("state", currentState.name());
                }

                if (!row.has("attempts")) row.put("attempts", 0);
                if (!row.has("generationClickedAtMs")) row.put("generationClickedAtMs", 0L);
                if (!row.has("lastErrorCode")) row.put("lastErrorCode", "");
                if (!row.has("lastErrorDetail")) row.put("lastErrorDetail", "");
                if (!row.has("retryHistory")) row.put("retryHistory", new JSONArray());
            } catch (JSONException ignored) {
            }
            result.add(row);
        }
        return result;
    }

    public static void updateSceneState(
        ProjectRepository repo,
        String projectId,
        int sceneNumber,
        SceneState state,
        String errorCode,
        String errorDetail,
        Long generationClickedAtMs,
        JSONObject clipMeta
    ) {
        if (repo == null || projectId == null || sceneNumber < 1) {
            return;
        }
        repo.updateWorkflowArtifacts(projectId, data -> {
            List<String> prompts = readStrings(data.optJSONArray("chatgptAnimationPrompts"));
            if (prompts.isEmpty() && sceneNumber > 0) {
                // Keep at least up to sceneNumber placeholders if prompts not loaded
                for (int i = 0; i < sceneNumber; i++) {
                    prompts.add("");
                }
            }
            List<JSONObject> rows = reconcileScenes(
                data,
                prompts,
                data.optJSONArray("generatedImages"),
                data.optJSONArray("generatedClips")
            );
            JSONArray out = new JSONArray();
            long now = System.currentTimeMillis();
            for (int i = 0; i < rows.size(); i++) {
                JSONObject row = rows.get(i);
                if (row.optInt("sceneNumber", 0) == sceneNumber) {
                    SceneState prevState = parseState(row.optString("state", "PENDING"));
                    row.put("state", state.name());
                    row.put("updatedAtMs", now);
                    if (state == SceneState.GENERATING && prevState != SceneState.GENERATING) {
                        row.put("attempts", row.optInt("attempts", 0) + 1);
                    }
                    if (generationClickedAtMs != null) {
                        row.put("generationClickedAtMs", generationClickedAtMs.longValue());
                    }
                    if (errorCode != null) {
                        row.put("lastErrorCode", errorCode);
                    }
                    if (errorDetail != null) {
                        row.put("lastErrorDetail", errorDetail);
                    }
                    if ((errorCode != null && !errorCode.isEmpty())
                        || (errorDetail != null && !errorDetail.isEmpty())) {
                        JSONArray hist = row.optJSONArray("retryHistory");
                        if (hist == null) hist = new JSONArray();
                        JSONObject ev = new JSONObject();
                        ev.put("timestampMs", now);
                        ev.put("state", state.name());
                        ev.put("code", errorCode != null ? errorCode : "");
                        ev.put("detail", errorDetail != null ? errorDetail : "");
                        hist.put(ev);
                        while (hist.length() > MAX_RETRY_HISTORY_PER_SCENE) {
                            hist.remove(0);
                        }
                        row.put("retryHistory", hist);
                    }
                    if (clipMeta != null) {
                        row.put("downloadedClipPath", clipMeta.optString("relativePath", ""));
                        row.put("downloadedClipSizeBytes", clipMeta.optLong("sizeBytes", 0L));
                        row.put("downloadedClipTimestampMs", clipMeta.optLong("verifiedAtMs", now));
                        row.put("downloadedClipSha256", clipMeta.optString("sha256", ""));
                        row.put("lastErrorCode", "");
                        row.put("lastErrorDetail", "");
                    }
                }
                out.put(row);
            }
            data.put("googleFlowScenes", out);
            data.put("googleFlowCurrentState", state.name());
            data.put("googleFlowCurrentScene", sceneNumber);
            if (errorDetail != null && !errorDetail.isEmpty()) {
                data.put("googleFlowLastError", (errorCode != null && !errorCode.isEmpty() ? (errorCode + ": ") : "") + errorDetail);
            } else if (state == SceneState.COMPLETED) {
                data.put("googleFlowLastError", "");
            }
        });
    }

    public static void appendDiagnostic(
        ProjectRepository repo,
        String projectId,
        int sceneNumber,
        String foregroundPackage,
        SceneState automationState,
        List<UiElementInfo> elements,
        String action,
        String result,
        String errorDetails
    ) {
        if (repo == null || projectId == null) {
            return;
        }
        final String uiSummary = summarizeElementsSafely(elements);
        final long now = System.currentTimeMillis();
        repo.updateWorkflowArtifacts(projectId, data -> {
            JSONArray logs = data.optJSONArray("googleFlowDiagnostics");
            if (logs == null) {
                logs = new JSONArray();
            }
            JSONObject entry = new JSONObject();
            entry.put("timestampMs", now);
            entry.put("timestampIso", toIsoUtc(now));
            entry.put("sceneNumber", sceneNumber);
            entry.put("foregroundPackage", foregroundPackage != null ? foregroundPackage : "");
            entry.put("automationState", automationState != null ? automationState.name() : SceneState.PENDING.name());
            entry.put("uiSummary", uiSummary);
            entry.put("action", action != null ? action : "");
            entry.put("result", result != null ? result : "");
            entry.put("errorDetails", errorDetails != null ? errorDetails : "");
            logs.put(entry);
            while (logs.length() > MAX_DIAGNOSTIC_LOGS) {
                logs.remove(0);
            }
            data.put("googleFlowDiagnostics", logs);
        });
    }

    /**
     * Marks a failed or waiting scene ready to retry without removing other completed clips.
     * Clears any stale in-flight Flow stage for that scene so Generate can be safely re-attempted.
     */
    public static boolean prepareSceneRetry(
        ProjectRepository repo,
        String projectId,
        int sceneNumber
    ) {
        if (repo == null || projectId == null || sceneNumber < 1) {
            return false;
        }
        return repo.updateWorkflowArtifacts(projectId, data -> {
            List<String> prompts = readStrings(data.optJSONArray("chatgptAnimationPrompts"));
            List<JSONObject> rows = reconcileScenes(
                data,
                prompts,
                data.optJSONArray("generatedImages"),
                data.optJSONArray("generatedClips")
            );
            JSONArray out = new JSONArray();
            long now = System.currentTimeMillis();
            boolean resetGenerationAttempt = data.optInt("googleFlowStageScene", 0) == sceneNumber
                || data.optInt("googleFlowGenerationProjectTitleScene", 0) == sceneNumber;
            for (JSONObject row : rows) {
                if (row.optInt("sceneNumber", 0) == sceneNumber) {
                    resetGenerationAttempt |= row.optLong("generationClickedAtMs", 0L) > 0L
                        || "FLOW_CLIP_ASPECT_RATIO_MISMATCH".equals(row.optString("lastErrorCode", ""));
                    if (parseState(row.optString("state", "PENDING")) != SceneState.COMPLETED) {
                        row.put("state", SceneState.PENDING.name());
                    }
                    row.put("generationClickedAtMs", 0L);
                    row.put("lastErrorCode", "");
                    row.put("lastErrorDetail", "");
                    row.put("updatedAtMs", now);
                    JSONArray hist = row.optJSONArray("retryHistory");
                    if (hist == null) hist = new JSONArray();
                    hist.put(new JSONObject()
                        .put("timestampMs", now)
                        .put("state", SceneState.PENDING.name())
                        .put("code", "USER_RETRY_REQUESTED")
                        .put("detail", "Scene retry queued by user."));
                    row.put("retryHistory", hist);
                }
                out.put(row);
            }
            data.put("googleFlowScenes", out);
            if (data.optInt("googleFlowStageScene", 0) == sceneNumber) {
                data.remove("googleFlowStage");
                data.remove("googleFlowStageScene");
                data.remove("googleFlowDownloadBaseline");
                data.remove("googleFlowGenerationRequestedAtMs");
            }
            if (data.optInt("googleFlowHighDemandRetryScene",0)==sceneNumber) {
                data.remove("googleFlowHighDemandRetryScene");
                data.remove("googleFlowHighDemandRetryCount");
                data.remove("googleFlowHighDemandRetryDueAtMs");
                data.remove("googleFlowHighDemandRetryActionAtMs");
            }
            if (resetGenerationAttempt && data.optInt("googleFlowActiveProjectTitleScene",0)==sceneNumber) {
                data.remove("googleFlowActiveProjectTitle");
                data.remove("googleFlowActiveProjectTitleScene");
            }
            // Retry is a new generation attempt, not a continuation of a previous downloaded
            // result or its composer. Keep the published source and verified artifacts intact.
            JSONObject selection = data.optJSONObject("googleFlowSelectionEvidence");
            if (resetGenerationAttempt && selection != null && selection.optInt("sceneNumber", 0) == sceneNumber) {
                data.remove("googleFlowSelectionEvidence");
            }
            if (resetGenerationAttempt && data.optInt("googleFlowPickerImageScene", 0) == sceneNumber) {
                data.remove("googleFlowPickerImageScene");
                data.remove("googleFlowPickerImageUri");
                data.remove("googleFlowPickerImageName");
            }
            if (data.optInt("googleFlowGenerationProjectTitleScene", 0) == sceneNumber) {
                data.remove("googleFlowGenerationProjectTitle");
                data.remove("googleFlowGenerationProjectTitleScene");
            }
            if (resetGenerationAttempt && data.optInt("googleFlowCurrentScene", 0) == sceneNumber) {
                data.put("googleFlowCheckpoint", "COMPOSER_READY");
            }
            data.put("googleFlowCurrentState", SceneState.PENDING.name());
            data.put("googleFlowCurrentScene", sceneNumber);
            data.put("googleFlowLastError", "");
        });
    }

    /**
     * Marks a scene SKIPPED only when explicitly confirmed by the user.
     */
    public static boolean markSceneSkipped(
        ProjectRepository repo,
        String projectId,
        int sceneNumber,
        boolean confirmed
    ) {
        if (!confirmed || repo == null || projectId == null || sceneNumber < 1) {
            return false;
        }
        return repo.updateWorkflowArtifacts(projectId, data -> {
            List<String> prompts = readStrings(data.optJSONArray("chatgptAnimationPrompts"));
            List<JSONObject> rows = reconcileScenes(
                data,
                prompts,
                data.optJSONArray("generatedImages"),
                data.optJSONArray("generatedClips")
            );
            JSONArray out = new JSONArray();
            long now = System.currentTimeMillis();
            for (JSONObject row : rows) {
                if (row.optInt("sceneNumber", 0) == sceneNumber) {
                    if (parseState(row.optString("state", "PENDING")) != SceneState.COMPLETED) {
                        row.put("state", SceneState.SKIPPED.name());
                        row.put("lastErrorCode", "SKIPPED_BY_USER");
                        row.put("lastErrorDetail", "Skipped by explicit user confirmation.");
                        row.put("updatedAtMs", now);
                    }
                }
                out.put(row);
            }
            data.put("googleFlowScenes", out);
            if (data.optInt("googleFlowStageScene", 0) == sceneNumber) {
                data.remove("googleFlowStage");
                data.remove("googleFlowStageScene");
                data.remove("googleFlowDownloadBaseline");
                data.remove("googleFlowGenerationRequestedAtMs");
            }
            data.put("googleFlowCurrentState", SceneState.SKIPPED.name());
            data.put("googleFlowCurrentScene", sceneNumber);
        });
    }

    public static boolean isSceneSkipped(JSONObject artifacts, int sceneNumber) {
        if (artifacts == null || sceneNumber < 1) return false;
        JSONArray scenes = artifacts.optJSONArray("googleFlowScenes");
        if (scenes == null) return false;
        for (int i = 0; i < scenes.length(); i++) {
            JSONObject s = scenes.optJSONObject(i);
            if (s != null && s.optInt("sceneNumber", 0) == sceneNumber) {
                return SceneState.SKIPPED.name().equalsIgnoreCase(s.optString("state", ""));
            }
        }
        return false;
    }

    public static int findFirstFailedScene(JSONObject artifacts) {
        if (artifacts == null) return -1;
        JSONArray scenes = artifacts.optJSONArray("googleFlowScenes");
        if (scenes == null) return -1;
        for (int i = 0; i < scenes.length(); i++) {
            JSONObject s = scenes.optJSONObject(i);
            if (s != null && SceneState.FAILED.name().equalsIgnoreCase(s.optString("state", ""))) {
                return s.optInt("sceneNumber", i + 1);
            }
        }
        return artifacts.optInt("googleFlowCurrentScene", -1);
    }

    /**
     * Builds the structured Flow Automation Report for dashboard and diagnostics UI.
     */
    public static JSONObject buildFlowReport(JSONObject artifacts) {
        JSONObject report = new JSONObject();
        try {
            if (artifacts == null) {
                report.put("totalScenes", 0);
                report.put("completedScenes", 0);
                report.put("pendingScenes", 0);
                report.put("failedScenes", 0);
                report.put("skippedScenes", 0);
                report.put("downloadedVideos", 0);
                report.put("verifiedVideos", 0);
                report.put("lastSuccessfulScene", 0);
                report.put("currentScene", 0);
                report.put("currentAutomationState", "IDLE");
                report.put("lastError", "");
                report.put("scenes", new JSONArray());
                report.put("diagnostics", new JSONArray());
                return report;
            }

            List<String> prompts = readStrings(artifacts.optJSONArray("chatgptAnimationPrompts"));
            int total = Math.max(prompts.size(), artifacts.optInt("sceneCount", 0));
            JSONArray clips = artifacts.optJSONArray("generatedClips");
            List<JSONObject> rows = reconcileScenes(
                artifacts,
                prompts,
                artifacts.optJSONArray("generatedImages"),
                clips
            );

            int completed = 0;
            int pending = 0;
            int failed = 0;
            int skipped = 0;
            int downloaded = 0;
            int verified = 0;
            int lastSuccess = 0;

            JSONArray scenesOut = new JSONArray();
            for (JSONObject row : rows) {
                scenesOut.put(row);
                SceneState st = parseState(row.optString("state", "PENDING"));
                int sn = row.optInt("sceneNumber", 0);
                String clipPath = row.optString("downloadedClipPath", "");
                String clipSha = row.optString("downloadedClipSha256", "");
                if (!clipPath.isEmpty()) downloaded++;
                if (!clipPath.isEmpty() && !clipSha.isEmpty()) verified++;
                if (st == SceneState.COMPLETED) {
                    completed++;
                    if (sn > lastSuccess) lastSuccess = sn;
                } else if (st == SceneState.FAILED) {
                    failed++;
                } else if (st == SceneState.SKIPPED) {
                    skipped++;
                } else {
                    pending++;
                }
            }
            if (rows.isEmpty() && total > 0) {
                pending = total;
            }
            if (clips != null) {
                downloaded = Math.max(downloaded, clips.length());
                int verifiedClipCount = 0;
                for (int i = 0; i < clips.length(); i++) {
                    JSONObject c = clips.optJSONObject(i);
                    if (c != null && !c.optString("sha256", "").isEmpty()) {
                        verifiedClipCount++;
                    }
                }
                verified = Math.max(verified, verifiedClipCount);
                if (lastSuccess == 0 && clips.length() > 0) {
                    JSONObject lastClip = clips.optJSONObject(clips.length() - 1);
                    if (lastClip != null) {
                        lastSuccess = lastClip.optInt("sceneNumber", clips.length());
                    }
                }
            }

            report.put("totalScenes", total);
            report.put("completedScenes", completed);
            report.put("pendingScenes", pending);
            report.put("failedScenes", failed);
            report.put("skippedScenes", skipped);
            report.put("downloadedVideos", downloaded);
            report.put("verifiedVideos", verified);
            report.put("lastSuccessfulScene", lastSuccess);
            report.put("currentScene", artifacts.optInt("googleFlowCurrentScene", artifacts.optInt("googleFlowStageScene", 0)));
            report.put("currentAutomationState", artifacts.optString("googleFlowCurrentState", artifacts.optString("googleFlowStage", "IDLE")));
            report.put("lastError", artifacts.optString("googleFlowLastError", ""));
            report.put("scenes", scenesOut);
            JSONArray diags = artifacts.optJSONArray("googleFlowDiagnostics");
            report.put("diagnostics", diags != null ? diags : new JSONArray());
        } catch (JSONException ignored) {
        }
        return report;
    }

    /**
     * Produces a privacy-safe UI summary listing visible controls without dumping long text/scripts.
     */
    static String summarizeElementsSafely(List<UiElementInfo> elements) {
        if (elements == null || elements.isEmpty()) {
            return "elements=0";
        }
        StringBuilder labels = new StringBuilder();
        int shown = 0;
        for (UiElementInfo el : elements) {
            if (el == null) continue;
            String label = !el.contentDesc.isEmpty() ? el.contentDesc
                : (!el.text.isEmpty() ? el.text : el.viewId);
            label = label == null ? "" : label.trim().replaceAll("\\s+", " ");
            if (label.isEmpty() || label.length() > 28) continue;
            if (shown > 0) labels.append(", ");
            labels.append(label);
            shown++;
            if (shown >= 8) break;
        }
        return "elements=" + elements.size() + (shown > 0 ? (" [" + labels + "]") : "");
    }

    private static List<String> readStrings(JSONArray arr) {
        List<String> list = new ArrayList<>();
        if (arr == null) return list;
        for (int i = 0; i < arr.length(); i++) {
            String s = arr.optString(i, "").trim();
            if (!s.isEmpty()) list.add(s);
        }
        return list;
    }

    private static JSONObject cloneJsonObject(JSONObject src) {
        if (src == null) return new JSONObject();
        try {
            return new JSONObject(src.toString());
        } catch (JSONException e) {
            return new JSONObject();
        }
    }

    private static String shortSha(String input) {
        if (input == null) return "";
        String hex = ProjectRepository.computeSha256Hex(input.getBytes(StandardCharsets.UTF_8));
        return shortHex(hex);
    }

    private static String shortHex(String hex) {
        if (hex == null || hex.length() <= 10) return hex != null ? hex : "";
        return hex.substring(0, 10);
    }

    private static String toIsoUtc(long millis) {
        SimpleDateFormat sdf = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US);
        sdf.setTimeZone(TimeZone.getTimeZone("UTC"));
        return sdf.format(new Date(millis));
    }
}
