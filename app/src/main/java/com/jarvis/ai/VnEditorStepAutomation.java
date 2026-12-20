package com.jarvis.ai;

import com.jarvis.ai.AutomationDriver.ActionOutcome;
import com.jarvis.ai.AutomationDriver.UiElementInfo;
import com.jarvis.ai.FinalVideoComposer.FinalVideoRenderer;
import com.jarvis.ai.FinalVideoComposer.RenderResult;
import com.jarvis.ai.FinalVideoComposer.Sample4RenderPlan;
import com.jarvis.ai.ProjectRepository.AudioVerificationResult;
import com.jarvis.ai.ProjectRepository.ProjectResult;
import com.jarvis.ai.TaskModels.StepOutcome;
import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Phase 2 Step 8 Sample 4 Final Production & VN Editor fallback handler:
 * - Re-verifies every scene video clip (order + SHA-256 + readable stream) and untouched voice-over.
 * - Builds and persists the approved Sample 4 production profile, render plan, 15% SFX cue sheet
 *   (soft pop, click, whoosh, swipe — zero background music), and voice-over sync metadata.
 * - When a {@link FinalVideoRenderer} is configured, automatically renders the final 16:9 MP4
 *   in-app, verifies it via {@link ArtifactVerifier#verifyFinalSample4Mp4Output}, persists
 *   {@code finalExportedVideo}, and completes Step 8 so Step 9 runs automatically.
 * - If no renderer is configured or device codec rendering fails, falls back honestly to the
 *   verified VN Editor handoff with the full Sample 4 editing sequence (never faking completion).
 */
public class VnEditorStepAutomation {

    private static final long FOREGROUND_TIMEOUT_MS = 6000L;

    private final ProjectRepository projectRepository;
    private final AutomationDriver driver;
    private final long foregroundTimeoutMs;
    private final ArtifactVerifier artifactVerifier;
    private final FinalVideoRenderer videoRenderer;

    public VnEditorStepAutomation(ProjectRepository projectRepository, AutomationDriver driver) {
        this(
            projectRepository,
            driver,
            FOREGROUND_TIMEOUT_MS,
            new ArtifactVerifier(),
            new FinalVideoComposer.AndroidSample4VideoRenderer()
        );
    }

    public VnEditorStepAutomation(
        ProjectRepository projectRepository,
        AutomationDriver driver,
        long foregroundTimeoutMs
    ) {
        this(projectRepository, driver, foregroundTimeoutMs, new ArtifactVerifier(), null);
    }

    VnEditorStepAutomation(
        ProjectRepository projectRepository,
        AutomationDriver driver,
        long foregroundTimeoutMs,
        ArtifactVerifier artifactVerifier
    ) {
        this(projectRepository, driver, foregroundTimeoutMs, artifactVerifier, null);
    }

    VnEditorStepAutomation(
        ProjectRepository projectRepository,
        AutomationDriver driver,
        long foregroundTimeoutMs,
        ArtifactVerifier artifactVerifier,
        FinalVideoRenderer videoRenderer
    ) {
        this.projectRepository = projectRepository;
        this.driver = driver;
        this.foregroundTimeoutMs = foregroundTimeoutMs;
        this.artifactVerifier = artifactVerifier;
        this.videoRenderer = videoRenderer;
    }

    public StepOutcome execute(String projectId) {
        ProjectResult loaded = projectRepository.loadProject(projectId);
        AudioVerificationResult audioCheck = projectRepository.verifyProjectAudio(projectId);
        if (!loaded.ok || loaded.project == null || !audioCheck.verified) {
            return StepOutcome.waitingUser(
                "Final Production: मूल Voice-over audio सत्यापित नहीं है (" + audioCheck.detail + ")।",
                "VOICE_OVER_UNVERIFIED",
                "मूल Voice-over सेव व SHA-256 सत्यापित करें, फिर Resume दबाएँ।"
            );
        }

        JSONObject artifacts = projectRepository.loadWorkflowArtifacts(projectId);
        JSONArray clips = artifacts != null ? artifacts.optJSONArray("generatedClips") : null;
        int expectedSceneCount = artifacts != null ? artifacts.optInt("sceneCount", 0) : 0;
        if (clips == null || clips.length() == 0 || expectedSceneCount <= 0
            || clips.length() != expectedSceneCount) {
            return StepOutcome.waitingUser(
                "Final Production: सभी scene के video clips उपलब्ध नहीं हैं ("
                    + (clips != null ? clips.length() : 0) + "/" + expectedSceneCount + ").",
                "VIDEO_CLIP_COUNT_MISMATCH",
                "Google Flow के सभी scene clips को सही क्रम में पूरा और Import करें।"
            );
        }

        JSONArray scenesJson = artifacts.optJSONArray("scenes");
        List<String> sceneScripts = new ArrayList<>(clips.length());
        List<String> clipPaths = new ArrayList<>(clips.length());
        List<Long> clipDurationsMs = new ArrayList<>(clips.length());
        List<Integer> clipWidths = new ArrayList<>(clips.length());
        List<Integer> clipHeights = new ArrayList<>(clips.length());

        // Re-verify every clip immediately before rendering or VN handoff.
        for (int i = 0; i < clips.length(); i++) {
            JSONObject clip = clips.optJSONObject(i);
            int expectedSceneNumber = i + 1;
            if (clip == null || clip.optInt("sceneNumber", -1) != expectedSceneNumber) {
                return StepOutcome.waitingUser(
                    "Final Production: Scene " + expectedSceneNumber + " का clip क्रम गलत है।",
                    "VIDEO_CLIP_ORDER_INVALID",
                    "Google Flow clips को Scene 1 से " + expectedSceneCount
                        + " तक सही क्रम में Import करें।"
                );
            }
            String relativePath = clip.optString("relativePath", "");
            String expectedSha = clip.optString("sha256", "");
            File clipFile = projectRepository.resolveArtifactFile(projectId, relativePath);
            ArtifactVerifier.ArtifactCheckResult check =
                artifactVerifier.verifyVideoClipFile(clipFile, expectedSha);
            if (!check.verified) {
                return StepOutcome.waitingUser(
                    "Final Production: Scene " + expectedSceneNumber
                        + " का video clip verify नहीं हुआ (" + check.status + ": " + check.detail + ").",
                    "VIDEO_CLIP_REVERIFICATION_FAILED",
                    "Google Flow से Scene " + expectedSceneNumber
                        + " का clip दोबारा download/import करें; मूल voice-over सुरक्षित रहेगा।"
                );
            }
            String scriptExcerpt = "";
            if (scenesJson != null && i < scenesJson.length()) {
                JSONObject sObj = scenesJson.optJSONObject(i);
                if (sObj != null) {
                    scriptExcerpt = sObj.optString("scriptExcerpt", "");
                }
            }
            sceneScripts.add(scriptExcerpt);
            clipPaths.add(clipFile.getAbsolutePath());
            clipDurationsMs.add(check.durationMs > 0L ? check.durationMs : clip.optLong("durationMs", 0L));
            clipWidths.add(check.width > 0 ? check.width : clip.optInt("width", 0));
            clipHeights.add(check.height > 0 ? check.height : clip.optInt("height", 0));
        }

        // Build & persist the approved Sample 4 production profile and deterministic render plan.
        Sample4RenderPlan plan = FinalVideoComposer.buildRenderPlan(
            projectId,
            sceneScripts,
            clipPaths,
            clipDurationsMs,
            clipWidths,
            clipHeights,
            null
        );
        JSONArray sequence = buildEditingSequence(loaded.project, clips);
        JSONObject profileJson = Sample4StyleProfile.toMetadataJson();
        JSONObject planJson = plan.toJson();
        JSONArray sfxJson = planJson.optJSONArray("sfxCues");
        JSONObject syncJson = plan.voiceOverAnalysis != null ? plan.voiceOverAnalysis.toJson() : new JSONObject();

        projectRepository.updateWorkflowArtifacts(projectId, art -> {
            art.put("sample4ProductionProfile", profileJson);
            art.put("sample4RenderPlan", planJson);
            art.put("sample4SfxCues", sfxJson != null ? sfxJson : new JSONArray());
            art.put("sample4VoiceOverSync", syncJson);
            art.put("vnEditingSequence", sequence);
            art.put("vnOriginalVoiceOverSha256", loaded.project.voiceOverSha256);
            art.put("vnOriginalVoiceOverName", loaded.project.voiceOverFileName);
        });

        // Attempt automatic in-app Sample 4 MP4 rendering when a renderer is attached.
        String renderFailureNote = "";
        if (videoRenderer != null) {
            File voiceOverFile = resolveVoiceOverFile(projectId, loaded.project);
            File finalDir = projectRepository.resolveArtifactFile(projectId, "artifacts/final");
            if (finalDir != null && !finalDir.exists()) {
                finalDir.mkdirs();
            }
            File outputMp4 = finalDir != null
                ? new File(finalDir, "final_sample4.mp4")
                : null;

            RenderResult render = videoRenderer.render(plan, voiceOverFile, outputMp4);
            if (render != null && render.ok && render.outputFile != null) {
                long expectedVoMs = render.voiceOverAnalysis != null
                    ? render.voiceOverAnalysis.totalDurationMs
                    : render.durationMs;
                ArtifactVerifier.ArtifactCheckResult finalCheck =
                    artifactVerifier.verifyFinalSample4Mp4Output(
                        render.outputFile,
                        "",
                        expectedVoMs
                    );
                if (finalCheck.verified) {
                    JSONArray finalSfxArr = new JSONArray();
                    for (SoundEffectSynthesizer.SfxCue cue : render.sfxCues) {
                        finalSfxArr.put(cue.toJson());
                    }
                    JSONObject finalSyncJson = render.voiceOverAnalysis != null
                        ? render.voiceOverAnalysis.toJson()
                        : syncJson;

                    projectRepository.updateWorkflowArtifacts(projectId, art -> {
                        art.put("sample4SfxCues", finalSfxArr);
                        art.put("sample4VoiceOverSync", finalSyncJson);
                        JSONObject finalMeta = new JSONObject();
                        finalMeta.put("fileName", render.outputFile.getName());
                        finalMeta.put("relativePath", "artifacts/final/" + render.outputFile.getName());
                        finalMeta.put("filePath", render.outputFile.getAbsolutePath());
                        finalMeta.put("verified", true);
                        finalMeta.put("autoRendered", true);
                        finalMeta.put("status", finalCheck.status);
                        finalMeta.put("sizeBytes", finalCheck.sizeBytes);
                        finalMeta.put("sha256", finalCheck.sha256);
                        finalMeta.put("width", finalCheck.width);
                        finalMeta.put("height", finalCheck.height);
                        finalMeta.put("aspectRatio", "16:9");
                        finalMeta.put("durationMs", finalCheck.durationMs);
                        finalMeta.put("voiceOverDurationMs", expectedVoMs);
                        finalMeta.put("hasVideoTrack", finalCheck.hasVideoTrack);
                        finalMeta.put("hasAudioTrack", finalCheck.hasAudioTrack);
                        finalMeta.put("mimeType", finalCheck.mimeType);
                        finalMeta.put("sample4Profile", Sample4StyleProfile.PROFILE_ID);
                        finalMeta.put("sfxVolumePercent", Math.round(Sample4StyleProfile.SFX_VOLUME_RATIO * 100f));
                        finalMeta.put("sfxCueCount", render.sfxCues.size());
                        finalMeta.put("backgroundMusicAllowed", false);
                        finalMeta.put("voiceOverUnchanged", true);
                        finalMeta.put("sceneCount", clips.length());
                        finalMeta.put("sceneOrderVerified", plan.isSceneOrderStrict());
                        finalMeta.put("verifiedAtMs", System.currentTimeMillis());
                        art.put("finalExportedVideo", finalMeta);
                    });

                    return StepOutcome.completed(String.format(
                        Locale.US,
                        "Sample 4 Final MP4 rendered & verified (%dx%d, %.1fs, 16:9, %d SFX cues @ 15%%, no BGM, VO untouched).",
                        finalCheck.width,
                        finalCheck.height,
                        finalCheck.durationMs / 1000.0,
                        render.sfxCues.size()
                    ));
                }
                renderFailureNote = "Auto-render output failed verification ("
                    + finalCheck.status + ": " + finalCheck.detail + "). ";
            } else if (render != null && !render.detail.isEmpty()) {
                renderFailureNote = "Auto-render unavailable (" + render.status + ": " + render.detail + "). ";
            }
        }

        // Honest fallback: VN Editor handoff with complete Sample 4 editing specification.
        String verifiedVnPkg = driver.getVerifiedPackage("vn_editor");
        if (verifiedVnPkg == null || verifiedVnPkg.trim().isEmpty()) {
            return StepOutcome.waitingUser(
                renderFailureNote + "VN Editor तैयार है (" + clips.length() + " clips + original audio '"
                    + loaded.project.voiceOverFileName + "'), लेकिन VN Editor package ID device पर verify नहीं है।",
                "VN_MANUAL_EXPORT_REQUIRED",
                "VN Editor खोलें: " + clips.length() + " clips + मूल voice-over '"
                    + loaded.project.voiceOverFileName + "' जोड़ें, Sample 4 style (progressive reveals, smooth whole-page scroll, "
                    + "15% SFX pop/click/whoosh/swipe, no BGM) लागू करें, 16:9 high-quality MP4 export करें और JARVIS में Import करें।"
            );
        }

        boolean launched = driver.launchApp("vn_editor");
        String launchDetail;
        if (!launched) {
            launchDetail = "Verified VN package (" + verifiedVnPkg + ") सीधे लॉन्च नहीं हो सका।";
        } else if (!driver.isAccessibilityRegistered() || !driver.isAccessibilityConnected()) {
            launchDetail = "VN Editor (" + verifiedVnPkg + ") लॉन्च किया गया।";
        } else {
            ActionOutcome fg = driver.waitForForeground("vn_editor", foregroundTimeoutMs);
            if (fg.ok) {
                UiElementInfo newProjBtn = findNewProjectButton(fg.elements);
                if (newProjBtn != null) {
                    driver.click(
                        newProjBtn.viewId,
                        newProjBtn.contentDesc,
                        newProjBtn.text,
                        "vn_editor"
                    );
                }
                launchDetail = "VN Editor (" + verifiedVnPkg + ") foreground में खोला गया।";
            } else {
                launchDetail = "VN Editor लॉन्च किया गया (" + fg.detail + ")।";
            }
        }

        return StepOutcome.waitingUser(
            renderFailureNote + launchDetail + " मूल Voice-over (" + loaded.project.voiceOverFileName + ") सुरक्षित है।",
            "VN_MANUAL_EXPORT_REQUIRED",
            "Sample 4 नियमों के अनुसार करें: (1) " + clips.length() + " verified clips जोड़ें, "
                + "(2) मूल voice-over '" + loaded.project.voiceOverFileName + "' untouched sync करें, "
                + "(3) smooth whole-page scroll transitions व 15% SFX (pop/click/whoosh/swipe, no BGM) जोड़ें, "
                + "(4) 16:9 high-quality MP4 export करके JARVIS में '🎬 Import Final MP4' चुनें या Confirm Step दबाएँ।"
        );
    }

    private File resolveVoiceOverFile(String projectId, ProjectRepository.YouTubeProject project) {
        if (project == null) return null;
        if (project.voiceOverRelativePath != null && !project.voiceOverRelativePath.trim().isEmpty()) {
            File rel = projectRepository.resolveArtifactFile(projectId, project.voiceOverRelativePath);
            if (rel != null && rel.exists() && rel.canRead()) {
                return rel;
            }
            File direct = new File(project.voiceOverRelativePath);
            if (direct.exists() && direct.canRead()) {
                return direct;
            }
        }
        return null;
    }

    static JSONArray buildEditingSequence(
        ProjectRepository.YouTubeProject project,
        JSONArray clips
    ) {
        JSONArray seq = new JSONArray();
        seq.put("1. Import " + clips.length() + " verified video clips in strict scene order (16:9, highest source quality).");
        seq.put("2. Add original Hindi voice-over untouched (no speed/pitch change): " + project.voiceOverFileName
            + " (sha256=" + (project.voiceOverSha256.length() >= 12
            ? project.voiceOverSha256.substring(0, 12) + "…"
            : project.voiceOverSha256) + ").");
        seq.put("3. Maintain approved Sample 4 progressive reveals synced to speech with natural gaps (no zoom/shake/flash).");
        seq.put("4. Preserve original Hindi text, colors, and infographic quality; never cut an animation before completion.");
        seq.put("5. Add soft pop/click/whoosh/swipe SFX at 15% volume synced to reveals & scroll transitions (zero background music).");
        seq.put("6. Use smooth whole-page scroll-off transitions, export high-quality 16:9 MP4, and verify in Step 9.");
        return seq;
    }

    private static UiElementInfo findNewProjectButton(List<UiElementInfo> elements) {
        if (elements == null) {
            return null;
        }
        for (UiElementInfo el : elements) {
            if (el == null || !el.enabled || !el.clickable) {
                continue;
            }
            String combined = (el.text + " " + el.contentDesc + " " + el.viewId).toLowerCase(Locale.ROOT);
            if (combined.contains("new project") || combined.contains("create project")) {
                return el;
            }
        }
        return null;
    }
}
