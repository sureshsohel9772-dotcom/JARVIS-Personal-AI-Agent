package com.jarvis.ai;

import java.io.File;
import com.jarvis.ai.AutomationDriver.ActionOutcome;
import com.jarvis.ai.AutomationDriver.UiElementInfo;
import com.jarvis.ai.ProjectRepository.AudioVerificationResult;
import com.jarvis.ai.ProjectRepository.ProjectResult;
import com.jarvis.ai.TaskModels.StepOutcome;
import java.util.List;
import java.util.Locale;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Phase 2 Step 8 VN Editor handoff handler:
 * verifies video clips and original user voice-over (never replacing or altering original audio),
 * persists the ordered editing sequence in workflow_artifacts.json,
 * launches the device-verified VN Editor app, attempts safe labeled entry actions if exposed,
 * and enters WAITING_USER for reliable manual timeline editing & 1080p MP4 export.
 */
public class VnEditorStepAutomation {

    private static final long FOREGROUND_TIMEOUT_MS = 6000L;

    private final ProjectRepository projectRepository;
    private final AutomationDriver driver;
    private final long foregroundTimeoutMs;
    private final ArtifactVerifier artifactVerifier;

    public VnEditorStepAutomation(ProjectRepository projectRepository, AutomationDriver driver) {
        this(projectRepository, driver, FOREGROUND_TIMEOUT_MS, new ArtifactVerifier());
    }

    public VnEditorStepAutomation(
        ProjectRepository projectRepository,
        AutomationDriver driver,
        long foregroundTimeoutMs
    ) {
        this(projectRepository, driver, foregroundTimeoutMs, new ArtifactVerifier());
    }

    VnEditorStepAutomation(
        ProjectRepository projectRepository,
        AutomationDriver driver,
        long foregroundTimeoutMs,
        ArtifactVerifier artifactVerifier
    ) {
        this.projectRepository = projectRepository;
        this.driver = driver;
        this.foregroundTimeoutMs = foregroundTimeoutMs;
        this.artifactVerifier = artifactVerifier;
    }

    public StepOutcome execute(String projectId) {
        ProjectResult loaded = projectRepository.loadProject(projectId);
        AudioVerificationResult audioCheck = projectRepository.verifyProjectAudio(projectId);
        if (!loaded.ok || loaded.project == null || !audioCheck.verified) {
            return StepOutcome.waitingUser(
                "VN Editor Handoff: मूल Voice-over audio सत्यापित नहीं है (" + audioCheck.detail + ")।",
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
                "VN Editor Handoff: सभी scene के video clips उपलब्ध नहीं हैं ("
                    + (clips != null ? clips.length() : 0) + "/" + expectedSceneCount + ").",
                "VIDEO_CLIP_COUNT_MISMATCH",
                "Google Flow के सभी scene clips को सही क्रम में पूरा और Import करें।"
            );
        }

        // Re-verify every clip immediately before VN handoff. Do not trust only the
        // metadata written at download time: the file may have been moved, replaced,
        // truncated, or corrupted since Google Flow completed.
        for (int i = 0; i < clips.length(); i++) {
            JSONObject clip = clips.optJSONObject(i);
            int expectedSceneNumber = i + 1;
            if (clip == null || clip.optInt("sceneNumber", -1) != expectedSceneNumber) {
                return StepOutcome.waitingUser(
                    "VN Editor Handoff: Scene " + expectedSceneNumber + " का clip क्रम गलत है।",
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
                    "VN Editor Handoff: Scene " + expectedSceneNumber
                        + " का video clip verify नहीं हुआ (" + check.status + ": " + check.detail + ").",
                    "VIDEO_CLIP_REVERIFICATION_FAILED",
                    "Google Flow से Scene " + expectedSceneNumber
                        + " का clip दोबारा download/import करें; मूल voice-over सुरक्षित रहेगा।"
                );
            }
        }

        JSONArray sequence = buildEditingSequence(loaded.project, clips);
        projectRepository.updateWorkflowArtifacts(projectId, art -> {
            art.put("vnEditingSequence", sequence);
            art.put("vnOriginalVoiceOverSha256", loaded.project.voiceOverSha256);
            art.put("vnOriginalVoiceOverName", loaded.project.voiceOverFileName);
        });

        String verifiedVnPkg = driver.getVerifiedPackage("vn_editor");
        if (verifiedVnPkg == null || verifiedVnPkg.trim().isEmpty()) {
            return StepOutcome.waitingUser(
                "VN Editor तैयार है (" + clips.length() + " clips + original audio '"
                    + loaded.project.voiceOverFileName + "'), लेकिन VN Editor package ID device पर verify नहीं है।",
                "VN_MANUAL_EXPORT_REQUIRED",
                "VN Editor ऐप खोलें, " + clips.length() + " clips + मूल voice-over '"
                    + loaded.project.voiceOverFileName + "' जोड़ें, Ken Burns + Hindi Subtitles + SFX लगाएँ, "
                    + "1080p MP4 export करें और JARVIS में '🎬 Import Final MP4' या Confirm Step दबाएँ।"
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
            launchDetail + " मूल Voice-over (" + loaded.project.voiceOverFileName + ") सुरक्षित है।",
            "VN_MANUAL_EXPORT_REQUIRED",
            "VN Editor में क्रमवार कार्य करें: (1) " + clips.length() + " verified clips जोड़ें, "
                + "(2) मूल voice-over '" + loaded.project.voiceOverFileName + "' sync करें, "
                + "(3) Ken Burns zoom/pan व Hindi subtitles + sound effects जोड़ें, "
                + "(4) 1080p MP4 export करके JARVIS में '🎬 Import Final MP4' चुनें या Confirm Step दबाएँ।"
        );
    }

    static JSONArray buildEditingSequence(
        ProjectRepository.YouTubeProject project,
        JSONArray clips
    ) {
        JSONArray seq = new JSONArray();
        seq.put("1. Import " + clips.length() + " verified video clips in scene order.");
        seq.put("2. Add original user voice-over untouched: " + project.voiceOverFileName
            + " (sha256=" + (project.voiceOverSha256.length() >= 12
            ? project.voiceOverSha256.substring(0, 12) + "…"
            : project.voiceOverSha256) + ").");
        seq.put("3. Apply subtle Ken Burns zoom/pan matching narration pacing.");
        seq.put("4. Add Hindi subtitles matching exact original script without rewriting.");
        seq.put("5. Add light transition sound effects only (no background music/voice replacement).");
        seq.put("6. Export 1080p MP4 and import into JARVIS for Step 9 verification.");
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
