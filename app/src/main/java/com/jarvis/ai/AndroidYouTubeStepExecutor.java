package com.jarvis.ai;

import android.content.Context;
import com.jarvis.ai.ArtifactVerifier.ArtifactCheckResult;
import com.jarvis.ai.ProjectRepository.AudioVerificationResult;
import com.jarvis.ai.ProjectRepository.ProjectResult;
import com.jarvis.ai.TaskEngine.StepExecutor;
import com.jarvis.ai.TaskModels.ProductionStepType;
import com.jarvis.ai.TaskModels.StepOutcome;
import com.jarvis.ai.TaskModels.TaskRecord;
import com.jarvis.ai.TaskModels.TaskStepRecord;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Real Android step executor for the 9-step YouTube Production Workflow.
 * Integrates ProjectRepository, AccessibilityAutomationDriver, ChatGptStepAutomation,
 * MetaAiStepAutomation, GoogleFlowStepAutomation, VnEditorStepAutomation, and ArtifactVerifier.
 * Never fakes progress or marks any step COMPLETED without verified artifact/output checks.
 */
public class AndroidYouTubeStepExecutor implements StepExecutor {

    private final Context appContext;
    private final ProjectRepository projectRepository;
    private final AutomationDriver automationDriver;
    private final ArtifactVerifier artifactVerifier;
    private final ChatGptStepAutomation chatGptAutomation;
    private final MetaAiStepAutomation metaAiAutomation;
    private final LocalFinalVideoService finalEditor;
    private final LocalFinalVideoPublisher finalPublisher;
    private final java.util.concurrent.atomic.AtomicLong editorEpoch=new java.util.concurrent.atomic.AtomicLong();

    public AndroidYouTubeStepExecutor(Context context, ProjectRepository projectRepository) {
        this(
            context,
            projectRepository,
            new AccessibilityAutomationDriver(context),
            new ArtifactVerifier(),
            null
        );
    }

    public AndroidYouTubeStepExecutor(
        Context context,
        ProjectRepository projectRepository,
        MediaPermissionHelper.MediaPermissionController permissionController
    ) {
        this(
            context,
            projectRepository,
            new AccessibilityAutomationDriver(context),
            new ArtifactVerifier(),
            permissionController
        );
    }

    public AndroidYouTubeStepExecutor(
        Context context,
        ProjectRepository projectRepository,
        AutomationDriver automationDriver,
        ArtifactVerifier artifactVerifier
    ) {
        this(context, projectRepository, automationDriver, artifactVerifier, null);
    }

    public AndroidYouTubeStepExecutor(
        Context context,
        ProjectRepository projectRepository,
        AutomationDriver automationDriver,
        ArtifactVerifier artifactVerifier,
        MediaPermissionHelper.MediaPermissionController permissionController
    ) {
        if (context == null) {
            throw new IllegalArgumentException("Context is required.");
        }
        if (projectRepository == null) {
            throw new IllegalArgumentException("ProjectRepository is required.");
        }
        if (automationDriver == null) {
            throw new IllegalArgumentException("AutomationDriver is required.");
        }
        if (artifactVerifier == null) {
            throw new IllegalArgumentException("ArtifactVerifier is required.");
        }
        this.appContext = context.getApplicationContext();
        this.projectRepository = projectRepository;
        this.automationDriver = automationDriver;
        this.artifactVerifier = artifactVerifier;
        this.chatGptAutomation = new ChatGptStepAutomation(projectRepository, automationDriver);
        MediaPermissionHelper.MediaPermissionController resolvedPermController = permissionController != null
            ? permissionController
            : new MediaPermissionHelper.MediaPermissionController() {
                @Override
                public MediaPermissionHelper.PermissionStatus checkStatus() {
                    return MediaPermissionHelper.checkMediaPermission(appContext);
                }

                @Override
                public boolean requestPermission() {
                    return false;
                }
            };
        this.metaAiAutomation = new MetaAiStepAutomation(
            projectRepository,
            automationDriver,
            artifactVerifier,
            resolvedPermController,
            MediaStoreImageScanner.createAndroidScanner(appContext, 600L),
            new ImageArtifactImporter(appContext, projectRepository, artifactVerifier)
        );
        this.metaAiAutomation.setCloneAutoLauncher((projectId, sceneNumber, prompt) -> {
            String liveFg = JarvisAccessibilityService.getLiveForegroundPackageStatic();
            boolean staleRecovered = WhatsAppCloneSceneAssist.recoverIfStale(projectId, sceneNumber, liveFg);
            boolean active = WhatsAppCloneSceneAssist.isRunning();
            String launchFailure = "";
            String launchDetail = "";
            if (!active) {
                boolean started = JarvisAccessibilityService.startCloneSceneAssist(projectId, sceneNumber, prompt);
                active = started;
                if (!started) {
                    launchFailure = "ACCESSIBILITY_SERVICE_UNAVAILABLE";
                    launchDetail = "Accessibility Service unavailable or another Clone session is actively running. Enable JARVIS Accessibility and press Resume.";
                }
            }
            if (active && launchFailure.isEmpty()) {
                // V1548/V1552: Keep observing whether newly started OR already running through
                // automatic image recovery, card tap, viewer verify, download, SHA-256 verification,
                // automatic Back, and next-scene continuation!
                WhatsAppCloneImageRecovery.CloneObserverBudget observer =
                    new WhatsAppCloneImageRecovery.CloneObserverBudget(
                        android.os.SystemClock.elapsedRealtime(), 180000L, sceneNumber);
                while (WhatsAppCloneSceneAssist.isRunning()) {
                    JSONObject cur = WhatsAppCloneSceneAssist.result();
                    String curStage = cur != null ? cur.optString("stage", "") : "";
                    long now = android.os.SystemClock.elapsedRealtime();
                    if (cur != null) observer.observe(now, cur.optInt("scene", sceneNumber),
                        cur.optInt("verifiedCount", sceneNumber - 1), curStage);
                    if (observer.expired(now)) break;
                    String curErr = cur != null ? cur.optString("failureReason", "") : "";
                    boolean restricted = cur != null && cur.optBoolean("profileRestricted", false);
                    if (restricted
                        || !curErr.isEmpty()
                        || WhatsAppCloneLauncher.EVENT_LAUNCH_FAILED.equals(curStage)
                        || WhatsAppCloneLauncher.EVENT_PROFILE_RESTRICTED.equals(curStage)
                        || WhatsAppCloneSceneAssist.STAGE_MANUAL_SEND_HANDOFF.equals(curStage)
                        || "ALL_IMAGES_VERIFIED".equals(curStage)
                        || "NEXT_SCENE_UNAVAILABLE".equals(curStage)
                        || "RETURN_CHAT_NOT_VERIFIED".equals(curStage)
                        || "AUTO_SAVE_STOPPED".equals(curStage)
                        || "AUTO_SAVE_UNAVAILABLE".equals(curStage)
                        || "NEW_IMAGE_NOT_OPENED".equals(curStage)
                        || "SEND_SUBMISSION_NOT_VERIFIED".equals(curStage)
                        || WhatsAppCloneImageRecovery.REASON_IMAGE_VIEWER_NOT_OPENED.equals(curStage)
                        || WhatsAppCloneImageRecovery.REASON_IMAGE_TAP_FAILED.equals(curStage)) {
                        break;
                    }
                    try {
                        Thread.sleep(250L);
                    } catch (InterruptedException ie) {
                        Thread.currentThread().interrupt();
                        break;
                    }
                }
                active = WhatsAppCloneSceneAssist.isRunning();
            }
            JSONObject res = WhatsAppCloneSceneAssist.result();
            String stage = res != null ? res.optString("stage", WhatsAppCloneSceneAssist.STAGE_AUTO_MODE_ACTIVE) : WhatsAppCloneSceneAssist.STAGE_AUTO_MODE_ACTIVE;
            String status = res != null ? res.optString("status", "") : "";
            String failureReason = !launchFailure.isEmpty()
                ? launchFailure
                : (res != null ? res.optString("failureReason", "") : "");
            String detail = !launchDetail.isEmpty()
                ? launchDetail
                : (res != null ? res.optString("detail", "") : "");
            String sendBounds = res != null ? res.optString("sendBounds", "") : "";
            String sendMethod = res != null ? res.optString("sendMethod", "") : "";
            String gestureResult = res != null ? res.optString("gestureResult", "") : "";
            String resolvedPkg = res != null ? res.optString("resolvedPackage", "") : "";
            String fgPkg = res != null ? res.optString("foregroundPackage", "") : "";
            if (fgPkg.isEmpty()) fgPkg = JarvisAccessibilityService.getLiveForegroundPackageStatic();
            int retryCount = res != null ? res.optInt("retryCount", 0) : 0;
            int verifiedCount = res != null ? res.optInt("verifiedCount", 0) : 0;
            boolean allDone = res != null && res.optBoolean("allScenesCompleted", false);
            boolean restricted = res != null && res.optBoolean("profileRestricted", false);
            boolean launchAttempted = res != null && res.optBoolean("launchAttempted", false);
            boolean fgVerified = res != null && res.optBoolean("foregroundVerified", false);
            boolean anyStaleRecovered = staleRecovered || (res != null && res.optBoolean("staleStateRecovered", false));
            JSONObject cd = res != null ? res.optJSONObject("composerDiagnostics") : null;
            if (cd != null && cd.length() > 0 && launchDetail.isEmpty()) {
                detail = detail + " [cand=" + cd.optInt("candidatesFound")
                    + ",len=" + cd.optInt("composerTextLength") + "/" + cd.optInt("expectedPromptLength")
                    + ",cls=" + cd.optString("placeholderClassification")
                    + ",rb=" + cd.optString("readbackResult")
                    + ",exact=" + cd.optBoolean("promptExactMatch")
                    + ",sendNode=" + cd.optString("sendNodeStatus")
                    + ",sendVis=" + cd.optString("sendVisualStatus") + "]";
            }
            if (res != null && launchDetail.isEmpty()) {
                String bMethod = res.optString("badgeMethod", "");
                String fCond = res.optString("failedCondition", "");
                String capStatus = res.optString("captureStatus", "");
                if (!bMethod.isEmpty() || !fCond.isEmpty() || !capStatus.isEmpty()) {
                    detail = detail + " [badgeMethod=" + bMethod
                        + ",failCond=" + fCond
                        + ",capture=" + capStatus + "]";
                }
                String ckpt = res.optString("sceneCheckpoint", "");
                int winId = res.optInt("windowId", -1);
                String tapC = res.optString("tapCoords", "");
                String imgB = res.optString("imageBounds", "");
                long elMs = res.optLong("elapsedMs", 0L);
                if (!ckpt.isEmpty() || winId >= 0 || !tapC.isEmpty() || !imgB.isEmpty()) {
                    detail = detail + " [ckpt=" + ckpt
                        + ",win=" + winId
                        + (imgB.isEmpty() ? "" : ",img=" + imgB)
                        + (tapC.isEmpty() ? "" : ",tap=" + tapC)
                        + ",elapsed=" + elMs + "ms]";
                }
            }
            StringBuilder trace = new StringBuilder();
            JSONArray stages = res != null ? res.optJSONArray("stages") : null;
            if (stages != null) {
                for (int i = 0; i < stages.length(); i++) {
                    if (i > 0) trace.append(" > ");
                    trace.append(stages.optString(i, ""));
                }
            }
            StringBuilder evTrace = new StringBuilder();
            JSONArray events = res != null ? res.optJSONArray("events") : null;
            if (events != null) {
                for (int i = 0; i < events.length(); i++) {
                    if (i > 0) evTrace.append(" > ");
                    evTrace.append(events.optString(i, ""));
                }
            }
            return new MetaAiStepAutomation.CloneAutoLaunchResult(
                active,
                stage,
                status,
                failureReason,
                detail,
                sendBounds,
                sendMethod,
                gestureResult,
                trace.toString(),
                resolvedPkg,
                fgPkg,
                retryCount,
                verifiedCount,
                allDone,
                anyStaleRecovered,
                restricted,
                launchAttempted,
                fgVerified,
                evTrace.toString()
            );
        });
        finalEditor=new LocalFinalVideoService(projectRepository,artifactVerifier,new AndroidLocalFinalExporter(appContext),appContext.getCacheDir());
        finalPublisher=new LocalFinalVideoPublisher(appContext);
    }

    public interface DiagnosticsSink {
        void onDiagnosticsUpdated(String projectId, TaskModels.LiveDiagnostics diagnostics);
    }

    private volatile DiagnosticsSink diagnosticsSink;

    public void setDiagnosticsSink(DiagnosticsSink sink) {
        this.diagnosticsSink = sink;
    }

    @Override
    public void cancelCurrentStep() {
        editorEpoch.incrementAndGet();
        automationDriver.cancelPendingOperations();
    }

    @Override
    public StepOutcome execute(TaskRecord task, TaskStepRecord step) {
        if (task == null || step == null) {
            return StepOutcome.fatalError("Missing task or step metadata.");
        }
        ProductionStepType stepType;
        try {
            stepType = ProductionStepType.valueOf(step.stepKey);
        } catch (IllegalArgumentException e) {
            return StepOutcome.fatalError("Unknown workflow step: " + step.stepKey);
        }

        final long epoch=editorEpoch.get();
        if (stepType.targetApp != null && !stepType.targetApp.isEmpty()) {
            automationDriver.beginSession(stepType.targetApp);
        } else {
            automationDriver.cancelPendingOperations();
        }

        DiagnosticsSink sink = this.diagnosticsSink;
        if (sink != null) {
            String expectedTarget = stepType.targetApp != null ? stepType.targetApp : "";
            boolean sameTargetDiagnostics = task.liveDiagnostics != null
                && !expectedTarget.isEmpty()
                && expectedTarget.equalsIgnoreCase(task.liveDiagnostics.expectedTargetApp);
            TaskModels.LiveDiagnostics initial = sameTargetDiagnostics
                ? task.liveDiagnostics.copy()
                : new TaskModels.LiveDiagnostics();
            initial.expectedTargetApp = expectedTarget;
            initial.resolvedTargetPackage = !expectedTarget.isEmpty()
                ? automationDriver.getVerifiedPackage(expectedTarget)
                : "";
            initial.actualForegroundApp = automationDriver.getObservedForegroundPackage();
            initial.currentAction = "RUNNING_" + stepType.name();
            initial.retryCount = Math.max(task.retryCount, step.attempts);
            initial.nextAction = stepType.displayName;
            initial.updatedAtMs = System.currentTimeMillis();
            sink.onDiagnosticsUpdated(task.projectId, initial);
        }

        StepOutcome outcome;
        switch (stepType) {
            case ORIGINAL_SCRIPT_LOAD:
                outcome = executeOriginalScriptLoad(task.projectId);
                break;
            case VOICE_OVER_VERIFY:
                outcome = executeVoiceOverVerify(task.projectId);
                break;
            case SCRIPT_SCENE_SEGMENTATION:
                outcome = executeSceneSegmentation(task.projectId);
                break;
            case CHATGPT_IMAGE_PROMPT_GENERATION:
                outcome = chatGptAutomation.execute(task.projectId, true);
                break;
            case CHATGPT_ANIMATION_PROMPT_GENERATION:
                outcome = chatGptAutomation.execute(task.projectId, false);
                break;
            case META_AI_IMAGE_GENERATION:
                outcome = metaAiAutomation.execute(
                    task.projectId,
                    Math.max(task.retryCount, step.attempts),
                    sink != null
                        ? diag -> sink.onDiagnosticsUpdated(task.projectId, diag)
                        : null
                );
                break;
            case GOOGLE_FLOW_VIDEO_GENERATION:
                outcome = prepareNativeAnimation(task.projectId,epoch);
                break;
            case VN_EDITOR_HANDOFF:
                outcome = executeLocalEditor(task.projectId,epoch,sink);
                break;
            case FINAL_OUTPUT_VERIFICATION:
                outcome = executeLocalFinalVerification(task.projectId,epoch,sink);
                break;
            default:
                return StepOutcome.fatalError("Unhandled step: " + step.stepKey);
        }
        if (outcome != null && outcome.type == StepOutcome.Type.COMPLETED
            && stepType.targetApp != null && !stepType.targetApp.isEmpty()) {
            automationDriver.cancelPendingOperations();
        }
        return outcome;
    }

    private StepOutcome executeOriginalScriptLoad(String projectId) {
        ProjectResult res = projectRepository.loadProject(projectId);
        if (!res.ok || res.project == null) {
            return StepOutcome.waitingUser(
                "Original Hindi Script अभी Repository में सेव नहीं है।",
                "PROJECT_SCRIPT_MISSING",
                "YouTube Video Project में अपनी Hindi Script डालकर Save Project दबाएँ, फिर Confirm Step करें।"
            );
        }
        if (res.project.originalScript == null || res.project.originalScript.trim().isEmpty()) {
            return StepOutcome.waitingUser(
                "Saved project में Original Hindi Script खाली है।",
                "PROJECT_SCRIPT_EMPTY",
                "Original Hindi Script भरें और Save Project करके Confirm Step दबाएँ।"
            );
        }
        return StepOutcome.completed(
            "Original Hindi script loaded (" + res.project.originalScript.length() + " chars)."
        );
    }

    private StepOutcome executeVoiceOverVerify(String projectId) {
        AudioVerificationResult check = projectRepository.verifyProjectAudio(projectId);
        if (!check.verified) {
            String reason = "SHA256_MISMATCH".equals(check.status)
                ? "VOICE_OVER_CHECKSUM_MISMATCH"
                : "VOICE_OVER_UNVERIFIED";
            return StepOutcome.waitingUser(
                "Voice-over audio सत्यापित नहीं हो पाया: " + check.detail,
                reason,
                "मूल Voice-over Audio चुनकर Save Project करें और फिर Confirm Step दबाएँ।"
            );
        }
        return StepOutcome.completed(
            "Voice-over SHA-256 verified (" + check.sizeBytes + " bytes, sha256="
                + shortSha(check.actualSha256) + ")."
        );
    }

    private StepOutcome executeSceneSegmentation(String projectId) {
        ProjectResult loaded = projectRepository.loadProject(projectId);
        if (!loaded.ok || loaded.project == null) {
            return StepOutcome.retryableError("Could not reload saved project for segmentation.");
        }
        List<String> scenes = YouTubeWorkflowPlanner.segmentScriptIntoScenes(
            loaded.project.originalScript
        );
        if (scenes.isEmpty()) {
            return StepOutcome.waitingUser(
                "Script से कोई valid scene segment नहीं बन सका।",
                "EMPTY_SCENE_SEGMENTS",
                "कम से कम एक पंक्ति की Hindi Script सेव करें और Confirm Step दबाएँ।"
            );
        }

        final String scriptSha = ProjectRepository.computeSha256Hex(
            loaded.project.originalScript.getBytes(StandardCharsets.UTF_8)
        );
        final JSONObject fresh = YouTubeWorkflowPlanner.buildWorkflowArtifactsJson(
            loaded.project,
            scenes
        );

        boolean updated = projectRepository.updateWorkflowArtifacts(projectId, existing -> {
            String previousScriptSha = existing.optString("originalScriptSha256", "");
            boolean scriptChanged = !previousScriptSha.isEmpty()
                && !previousScriptSha.equalsIgnoreCase(scriptSha);

            existing.put("projectId", fresh.optString("projectId", projectId));
            existing.put("title", fresh.optString("title", loaded.project.title));
            existing.put("voiceOverSha256", fresh.optString("voiceOverSha256", loaded.project.voiceOverSha256));
            existing.put("originalScriptSha256", scriptSha);
            existing.put("sceneCount", scenes.size());
            existing.put("videoProductionRoute",LocalFinalVideoService.NATIVE_ROUTE);
            existing.put("scenes", fresh.optJSONArray("scenes"));
            existing.put("imagePromptTemplate", fresh.optString("imagePromptTemplate", ""));
            existing.put("animationPromptTemplate", fresh.optString("animationPromptTemplate", ""));

            if (scriptChanged) {
                existing.remove("chatgptImagePrompts");
                existing.remove("chatgptImagePromptsRaw");
                existing.remove("chatgptImagePromptsSha256");
                existing.put("chatgptImagePromptsVerified", false);

                existing.remove("chatgptAnimationPrompts");
                existing.remove("chatgptAnimationPromptsRaw");
                existing.remove("chatgptAnimationPromptsSha256");
                existing.put("chatgptAnimationPromptsVerified", false);

                existing.remove("generatedImages");
                existing.remove("generatedClips");
                existing.remove("nativePreparedScenes");
                existing.remove("nativePreparedSignature");
                existing.remove("vnEditingSequence");
                existing.remove("finalExportedVideo");
            }
        });

        if (!updated) {
            return StepOutcome.retryableError("Failed to save workflow scene artifacts.");
        }
        // Best-effort offline model readiness check; never blocks or fails segmentation if offline.
        String modelNote = "";
        try {
            HindiAlignmentModelManager.ModelStatus ms = HindiAlignmentModelManager.inspect(appContext);
            modelNote = ms.ready
                ? " Offline Hindi alignment model ready."
                : " Offline Hindi alignment model will download automatically before rendering.";
        } catch (Throwable ignored) {}
        return StepOutcome.completed(
            "Script segmented into " + scenes.size() + " scenes without altering original script." + modelNote
        );
    }

    /** Step 7 verifies the original assets, not disposable intermediate videos. The
     * stable legacy step key is retained so existing tasks can Resume after upgrading. */
    private StepOutcome prepareNativeAnimation(String id,long epoch){
        try{
            LocalFinalVideoService.check(()->editorEpoch.get()!=epoch);
            int count=finalEditor.prepareNativeInputs(id,()->editorEpoch.get()!=epoch);
            // Return to our own dashboard if Meta AI (or an old Flow session) is visible.
            // No external app is launched and rendering does not depend on dashboard focus.
            JarvisAccessibilityService.openWorkflowPermissionDashboard(appContext);
            return StepOutcome.completed("JARVIS internal animation ready: "+count+" original images verified; no Google Flow clips required.");
        }catch(InterruptedException e){
            return StepOutcome.waitingUser("Internal preparation paused; original files safe.","LOCAL_ANIMATION_INTERRUPTED","Resume दबाएँ।");
        }catch(Exception e){
            return StepOutcome.waitingUser("JARVIS source verification: "+e.getMessage(),"LOCAL_ANIMATION_INPUT_INVALID","Meta AI images और मूल voice-over जाँचें, फिर Resume दबाएँ।");
        }
    }

    private StepOutcome executeLocalEditor(String id,long epoch,DiagnosticsSink sink){
        final int[] lastScene={0};
        final int[] lastTotal={0};
        final int[] lastParts={0};
        final int[] totalParts={0};
        final int[] verifiedImages={0};
        final String[] lastDims={""};
        final String[] lastAction={""};
        try{
            JSONObject existingArt=projectRepository.loadWorkflowArtifacts(id);
            if(existingArt!=null){
                JSONArray imgs=existingArt.optJSONArray("generatedImages");
                verifiedImages[0]=imgs!=null?imgs.length():0;
                lastTotal[0]=Math.max(existingArt.optInt("sceneCount",0),verifiedImages[0]);
            }
            int preparedCount=finalEditor.prepareNativeInputs(id,()->editorEpoch.get()!=epoch);
            if(preparedCount>0){
                verifiedImages[0]=preparedCount;
                lastTotal[0]=Math.max(lastTotal[0],preparedCount);
            }
            // V1017: Automatically ensure offline Vosk Hindi model is downloaded (once), initialized,
            // and aligned/cached before final render — zero manual button clicks needed.
            try{
                JarvisBackgroundWorkService.update(appContext,"JARVIS Hindi Alignment","Checking offline Hindi alignment…",0,true);
                HindiVoskAlignmentService.CachedAlignment aligned=HindiVoskAlignmentService.alignProject(
                    appContext,
                    projectRepository,
                    id,
                    true,
                    ()->editorEpoch.get()!=epoch,
                    (phase,pct,msg)->{
                        lastAction[0]="HINDI_ALIGN_"+phase;
                        JarvisBackgroundWorkService.update(appContext,"JARVIS Hindi Alignment",msg,Math.max(0,pct),pct<0);
                        if(sink!=null&&editorEpoch.get()==epoch){
                            TaskModels.LiveDiagnostics d=new TaskModels.LiveDiagnostics();
                            d.currentAction="HINDI_ALIGN_"+phase;
                            d.currentUiScreen="JARVIS_LOCAL_EDITOR";
                            d.expectedTargetApp="jarvis_local_editor";
                            d.totalScenes=lastTotal[0];
                            d.verifiedImageCount=verifiedImages[0];
                            d.nextAction=msg;
                            d.actualForegroundApp=automationDriver.getObservedForegroundPackage();
                            d.updatedAtMs=System.currentTimeMillis();
                            sink.onDiagnosticsUpdated(id,d);
                        }
                    },
                    (procMs,totMs)->{}
                );
                lastAction[0]=aligned.ok?"HINDI_ALIGN_READY":"HINDI_ALIGN_FALLBACK";
            }catch(InterruptedException ie){
                throw ie;
            }catch(Throwable alignErr){
                // Offline/network/model errors never crash workflow — honest acoustic fallback continues.
                lastAction[0]="HINDI_ALIGN_FALLBACK";
            }
            JarvisBackgroundWorkService.update(appContext,"JARVIS Video Export","Rendering Sample 3D V17 1080p video…",0,true);
            ArtifactCheckResult a=finalEditor.render(id,()->editorEpoch.get()!=epoch,action->{
                if(action!=null){
                    lastAction[0]=action;
                    java.util.regex.Matcher sm=java.util.regex.Pattern.compile("SCENE_(\\d+)_OF_(\\d+)_(\\d+x\\d+)_TO_(\\d+x\\d+)_(.+)").matcher(action);
                    if(sm.find()){
                        lastScene[0]=Integer.parseInt(sm.group(1));
                        lastTotal[0]=Integer.parseInt(sm.group(2));
                        lastDims[0]=sm.group(3)+" -> "+sm.group(4)+" ("+sm.group(5)+")";
                    }
                    java.util.regex.Matcher pm=java.util.regex.Pattern.compile("PART_(\\d+)_OF_(\\d+)").matcher(action);
                    if(pm.find()){
                        totalParts[0]=Integer.parseInt(pm.group(2));
                    }
                    java.util.regex.Matcher vpm=java.util.regex.Pattern.compile("VERIFIED_PARTS_(\\d+)_OF_(\\d+)").matcher(action);
                    if(vpm.find()){
                        lastParts[0]=Integer.parseInt(vpm.group(1));
                        totalParts[0]=Integer.parseInt(vpm.group(2));
                    }
                }
                if(sink!=null&&editorEpoch.get()==epoch){
                    TaskModels.LiveDiagnostics d=new TaskModels.LiveDiagnostics();
                    d.currentAction=action!=null?action:"";
                    d.currentUiScreen="JARVIS_LOCAL_EDITOR";
                    d.expectedTargetApp="jarvis_local_editor";
                    d.currentScene=lastScene[0];
                    d.totalScenes=lastTotal[0];
                    d.verifiedImageCount=verifiedImages[0];
                    d.decodedImageDimensions=lastDims[0];
                    d.verifiedClipCount=lastParts[0];
                    d.lastError="";
                    d.actualForegroundApp=automationDriver.getObservedForegroundPackage();
                    if(action!=null&&action.contains("PERCENT")){
                        String partSuffix=totalParts[0]>0?(" · Part "+Math.min(totalParts[0],lastParts[0]+1)+"/"+totalParts[0]):"";
                        d.nextAction="Exporting 1080p MP4"+partSuffix+" ("+action+")";
                    }else if(action!=null&&action.startsWith("SAMPLE3D_KEYWORDS_")){
                        d.nextAction="Sample 3D Poppins Bold keywords & voice-sync ready";
                    }else if(action!=null&&action.startsWith("SAMPLE4_PREFLIGHT_")){
                        d.nextAction="Preflight frame-safe validation complete: "+action;
                    }else if(action!=null&&action.startsWith("THERMAL_COOLING_PAUSE")){
                        d.nextAction="THERMAL_COOLING_PAUSE — waiting safely for device to cool before resuming";
                    }else if(action!=null&&action.startsWith("THERMAL_RECOVERY_READY")){
                        d.nextAction="THERMAL_RECOVERY_READY — safe temperature restored";
                    }else if(action!=null&&action.startsWith("AUTO_RESUMING_RENDER")){
                        d.nextAction="AUTO_RESUMING_RENDER — continuing from verified render parts";
                    }else if(action!=null&&action.startsWith("SAMPLE4_PART_RECOVERY_")){
                        d.nextAction="Automatic single-part recovery: "+action.replace('_',' ');
                    }else if(action!=null&&action.startsWith("DECODER_CALIBRATION_")){
                        d.nextAction=action.replace('_',' ');
                    }else if(action!=null&&action.startsWith("VERIFIER_DIAG_PNG_")){
                        d.nextAction="Saved verifier diagnostic PNG(s): "+action.replace('_',' ');
                    }else if(action!=null&&action.startsWith("SAMPLE4_ENCODED_VERIFY_")){
                        d.nextAction="Encoded pixel verification complete: "+action.replace('_',' ');
                    }else if(action!=null&&action.startsWith("LONG_VIDEO_SCENE_")){
                        d.nextAction=action.replace('_',' ');
                    }else if(action!=null&&action.startsWith("LONG_VIDEO_")){
                        String partSuffix=totalParts[0]>0?(" ("+lastParts[0]+"/"+totalParts[0]+" parts verified)"):"";
                        d.nextAction="Long-video checkpointed export"+partSuffix;
                    }else if(action!=null&&(action.startsWith("SAMPLE4_NORMALIZING_")||action.startsWith("SAMPLE4_CHECKING_SCENE_"))){
                        d.nextAction="Normalizing source images to 1920x1080 (originals preserved)";
                    }else{
                        d.nextAction="Verify and publish 1080p MP4";
                    }
                    d.updatedAtMs=System.currentTimeMillis();
                    sink.onDiagnosticsUpdated(id,d);
                }
            });
            return StepOutcome.completed("JARVIS Sample 3D Automatic Editing: "+a.width+"x"+a.height+", "+a.durationMs+"ms, Poppins Bold (700), original narration + 15% SFX.");
        }catch(InterruptedException e){
            return StepOutcome.waitingUser("Editing paused; original files safe.","LOCAL_FINAL_EDIT_INTERRUPTED","Resume दबाएँ।");
        }catch(Exception e){
            if(sink!=null&&editorEpoch.get()==epoch){
                TaskModels.LiveDiagnostics d=new TaskModels.LiveDiagnostics();
                d.currentAction=lastAction[0];
                d.currentUiScreen="JARVIS_LOCAL_EDITOR";
                d.expectedTargetApp="jarvis_local_editor";
                d.currentScene=lastScene[0];
                d.totalScenes=lastTotal[0];
                d.verifiedImageCount=verifiedImages[0];
                d.decodedImageDimensions=lastDims[0];
                d.verifiedClipCount=lastParts[0];
                d.lastError=e.getMessage()!=null?e.getMessage():"LOCAL_FINAL_EDIT_FAILED";
                d.actualForegroundApp=automationDriver.getObservedForegroundPackage();
                d.nextAction="Fix/inspect reported scene and tap Resume";
                d.updatedAtMs=System.currentTimeMillis();
                sink.onDiagnosticsUpdated(id,d);
            }
            if(e.getMessage()!=null&&(e.getMessage().contains("SAMPLE4_ARTWORK_TEXT_DETECTED")||e.getMessage().contains("SAMPLE4_ARTWORK_EMPTY_GROUP")))
                return StepOutcome.waitingUser("Sample 4 visual quality check: "+e.getMessage(),"SAMPLE4_ARTWORK_QUALITY_FAILED","बताए गए Scene की text-free original image जाँचें; पुरानी files सुरक्षित हैं।");
            return StepOutcome.waitingUser("JARVIS editor: "+e.getMessage(),"LOCAL_FINAL_EDIT_FAILED","Resume दबाएँ। पुराने clips और मूल script/audio सुरक्षित हैं।");
        }finally{
            JarvisBackgroundWorkService.stop(appContext);
        }
    }

    private static boolean validSketchTextEvidence(JSONObject meta,JSONArray images){
        String check=meta.optString("artworkTextCheck");
        String mode=meta.optString("renderMode");
        boolean v11=Sample4PagePlan.MODE.equals(mode)||"SAMPLE4_NATIVE_SKETCH_V16".equals(mode)||"SAMPLE4_NATIVE_SKETCH_V15".equals(mode)||"SAMPLE4_NATIVE_SKETCH_V14".equals(mode)||"SAMPLE4_NATIVE_SKETCH_V13".equals(mode)||"SAMPLE4_NATIVE_SKETCH_V12".equals(mode)||"SAMPLE4_NATIVE_SKETCH_V11".equals(mode),v10="SAMPLE4_NATIVE_SKETCH_V10".equals(mode);
        if("NATIVE_VECTOR_NO_AI_LETTERING".equals(check))
            return !v11&&!v10&&(meta.optJSONArray("adaptiveArtworkScenes")==null||meta.optJSONArray("adaptiveArtworkScenes").length()==0);
        if(!(v11||v10||"SAMPLE4_NATIVE_SKETCH_V8".equals(mode)||"SAMPLE4_NATIVE_SKETCH_V9".equals(mode))
            ||!(v11?"ORIGINAL_ARTWORK_OCR_ADVISORY_NATIVE_LABELS":"OCR_SCREENED_ARTWORK_NATIVE_LABELS").equals(check)||images==null)return false;
        JSONArray a=meta.optJSONArray("adaptiveArtworkScenes");
        if(a==null||a.length()==0)return false;
        java.util.Set<Integer> seen=new java.util.HashSet<>();
        for(int i=0;i<a.length();i++){
            int n=a.optInt(i,-1);
            if(n<1||n>images.length()||!seen.add(n))return false;
        }
        if(v11||v10){
            JSONArray recovery=meta.optJSONArray("nativeRecoveryScenes");
            if(a.length()!=images.length()||recovery==null||recovery.length()!=0||
                !"ALL_SOURCE_PARTS_RETAINED_SUPPLEMENT_ONLY_EMPTY_ALIGNED_CELL".equals(meta.optString("sourceArtworkPolicy")))return false;
        }
        if(v11){
            JSONArray warnings=meta.optJSONArray("artworkOcrWarnings");
            if(warnings==null)return false;
            java.util.Set<Integer> warned=new java.util.HashSet<>();
            for(int i=0;i<warnings.length();i++){
                JSONObject row=warnings.optJSONObject(i);
                if(row==null||!seen.contains(row.optInt("sceneNumber",-1))||
                    !warned.add(row.optInt("sceneNumber",-1))||row.optString("message").isEmpty())return false;
            }
        }
        return true;
    }
    private static boolean validArtworkRecovery(JSONObject meta,JSONArray images){
        String check=meta.optString("artworkTextCheck");
        JSONArray scenes=meta.optJSONArray("nativeRecoveryScenes");
        if("OFFLINE_HINDI_AND_LATIN_OCR_NO_TEXT_DETECTED".equals(check))
            return scenes==null||scenes.length()==0;
        if(!"SAMPLE4_NATIVE_ARTWORK_V3".equals(meta.optString("renderMode"))||
            !"OCR_REJECTED_ARTWORK_REPLACED_WITH_NATIVE_SKETCH".equals(check)||images==null||scenes==null||scenes.length()==0)return false;
        java.util.HashSet<Integer> seen=new java.util.HashSet<>();
        for(int i=0;i<scenes.length();i++){
            int number=scenes.optInt(i,0);
            if(number<1||number>images.length()||!seen.add(number))return false;
        }
        return true;
    }

    /** Structured Step 9 verification outcome carrying precise V1024 recovery flags. */
    static final class FinalVerificationResult {
        final StepOutcome outcome;
        final String errorCode;
        final boolean needsReverifyExistingMp4;
        final boolean needsFreshRender;
        final File resolvedFile;

        FinalVerificationResult(StepOutcome outcome, String errorCode,
                                boolean needsReverifyExistingMp4, boolean needsFreshRender,
                                File resolvedFile) {
            this.outcome = outcome;
            this.errorCode = errorCode == null ? "" : errorCode;
            this.needsReverifyExistingMp4 = needsReverifyExistingMp4;
            this.needsFreshRender = needsFreshRender;
            this.resolvedFile = resolvedFile;
        }
    }

    static int countVerifiedImages(JSONObject art) {
        if (art == null) return 0;
        JSONArray images = art.optJSONArray("generatedImages");
        if (images == null) return 0;
        int count = 0;
        for (int i = 0; i < images.length(); i++) {
            JSONObject row = images.optJSONObject(i);
            if (row != null && row.optString("sha256").matches("[0-9a-fA-F]{64}")
                && !row.optString("relativePath").isEmpty()) {
                count++;
            }
        }
        return count;
    }

    static int parseVerifySceneNumber(String action) {
        if (action == null) return -1;
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("VERIFY_SCENE_(\\d+)_OF_(\\d+)").matcher(action);
        return m.find() ? Integer.parseInt(m.group(1)) : -1;
    }

    static int parseVerifiedPartsCount(String action) {
        if (action == null) return -1;
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("VERIFIED_PARTS_(\\d+)_OF_(\\d+)").matcher(action);
        return m.find() ? Integer.parseInt(m.group(1)) : -1;
    }

    private void emitStep9Diagnostic(String id, long epoch, DiagnosticsSink sink, String action,
                                     String nextAction, String lastError, int scene, int total) {
        emitStep9Diagnostic(id, epoch, sink, action, nextAction, lastError, scene, total, -1, -1);
    }

    private void emitStep9Diagnostic(String id, long epoch, DiagnosticsSink sink, String action,
                                     String nextAction, String lastError, int scene, int total,
                                     int verifiedImages, int verifiedParts) {
        if (sink == null || editorEpoch.get() != epoch) return;
        TaskModels.LiveDiagnostics d = new TaskModels.LiveDiagnostics();
        d.currentAction = action != null ? action : "STEP9_VERIFYING_FINAL_MP4";
        d.currentUiScreen = "JARVIS_LOCAL_FINAL_VERIFY";
        d.expectedTargetApp = "jarvis_local_editor";
        d.currentScene = Math.max(0, scene);
        d.totalScenes = Math.max(0, total);
        if (verifiedImages >= 0) {
            d.verifiedImageCount = verifiedImages;
        }
        if (verifiedParts >= 0) {
            d.verifiedClipCount = verifiedParts;
        }
        d.lastError = lastError != null ? lastError : "";
        d.nextAction = nextAction != null ? nextAction : "Verify existing final MP4 and publish to Gallery";
        d.updatedAtMs = System.currentTimeMillis();
        sink.onDiagnosticsUpdated(id, d);
    }

    private StepOutcome executeLocalFinalVerification(String id, long epoch, DiagnosticsSink sink) {
        JSONObject art = projectRepository.loadWorkflowArtifacts(id);
        JSONObject meta = art == null ? null : art.optJSONObject("finalExportedVideo");
        int totalScenes = art == null ? 0 : art.optInt("sceneCount", 0);
        int verifiedImgs = countVerifiedImages(art);
        int[] liveScene = new int[]{0};
        int[] liveParts = new int[]{meta != null ? Math.max(0, meta.optInt("verifiedRenderParts", 0)) : 0};

        // V1025: Always verify an existing local MP4 FIRST — NEVER unconditionally restart Step 8.
        FinalVerificationResult result;
        if (meta == null) {
            emitStep9Diagnostic(id, epoch, sink, "STEP9_NO_EXISTING_FINAL_MP4_STARTING_LOCAL_EDIT",
                "Render final 1080p MP4 from verified assets", "", 0, totalScenes, verifiedImgs, liveParts[0]);
            StepOutcome edit = executeLocalEditor(id, epoch, sink);
            if (edit.type != StepOutcome.Type.COMPLETED) return edit;
            art = projectRepository.loadWorkflowArtifacts(id);
            verifiedImgs = countVerifiedImages(art);
            result = verifyFinalOutputDetailed(projectRepository, artifactVerifier, id);
        } else {
            emitStep9Diagnostic(id, epoch, sink, "STEP9_VERIFYING_EXISTING_MP4",
                "Validate SHA-256, input signature, scenes, encoded report, text evidence, and audio",
                "", liveScene[0], totalScenes, verifiedImgs, liveParts[0]);
            result = verifyFinalOutputDetailed(projectRepository, artifactVerifier, id);

            if (result.outcome.type != StepOutcome.Type.COMPLETED
                && LocalFinalVideoService.SOURCE.equals(meta.optString("source"))) {
                if (result.needsReverifyExistingMp4 && result.resolvedFile != null && result.resolvedFile.isFile()) {
                    // Zero re-encode recovery: re-verify ALL 133 scenes of the existing MP4 in place first.
                    emitStep9Diagnostic(id, epoch, sink, "STEP9_REVERIFYING_EXISTING_MP4_NO_RERENDER",
                        "Re-verifying existing MP4 in place (" + result.errorCode + ") without re-encoding",
                        "", liveScene[0], totalScenes, verifiedImgs, liveParts[0]);
                    try {
                        final int fixedVerifiedImgs = verifiedImgs;
                        JSONObject reverifyReport = finalEditor.reverifyExistingFinal(
                            id, result.resolvedFile, meta,
                            () -> editorEpoch.get() != epoch,
                            action -> {
                                int sc = parseVerifySceneNumber(action);
                                if (sc > 0) liveScene[0] = sc;
                                int vp = parseVerifiedPartsCount(action);
                                if (vp >= 0) liveParts[0] = vp;
                                String nextMsg = sc > 0
                                    ? ("Verifying Scene " + sc + "/" + totalScenes + " (no re-render)")
                                    : "In-place encoded verification (no re-render)";
                                emitStep9Diagnostic(id, epoch, sink, action, nextMsg, "",
                                    liveScene[0], totalScenes, fixedVerifiedImgs, liveParts[0]);
                            }
                        );
                        Sample4FinalVerificationContract.ReverifyDecision decision =
                            Sample4FinalVerificationContract.evaluateStep9ReverifyDecision(reverifyReport, totalScenes);
                        if (decision.isVerified()) {
                            liveScene[0] = totalScenes;
                            emitStep9Diagnostic(id, epoch, sink,
                                "STEP9_REVERIFY_VERIFIED_" + totalScenes + "_OF_" + totalScenes,
                                "All " + totalScenes + "/" + totalScenes + " scenes verified — publishing to " + LocalFinalVideoPublisher.FOLDER,
                                "", totalScenes, totalScenes, verifiedImgs, liveParts[0]);
                            art = projectRepository.loadWorkflowArtifacts(id);
                            verifiedImgs = countVerifiedImages(art);
                            result = verifyFinalOutputDetailed(projectRepository, artifactVerifier, id);
                        } else {
                            java.util.List<Integer> affectedParts = Sample4FinalVerificationContract.extractAffectedParts(reverifyReport);
                            String summary = Sample4FinalVerificationContract.summarizeFailedScenes(reverifyReport);
                            String timelineSrc = reverifyReport != null ? reverifyReport.optString("timelineSource", "UNKNOWN") : "UNKNOWN";
                            String topClass = decision.code;
                            int failedCount = reverifyReport != null ? reverifyReport.optInt("failedSceneCount", 0) : 0;
                            String recoveryAction = decision.recoveryAction;
                            boolean canAutoRecover =
                                Sample4FinalVerificationContract.REVERIFY_RETRYABLE_RECOVERY.equals(decision.status);
                            String sourceSha = meta.optString("sha256", "");
                            JSONObject prevRec = meta.optJSONObject("v1027RecoveryState");
                            if (prevRec == null) prevRec = meta.optJSONObject("v1026RecoveryState");
                            int priorAttempts = (prevRec != null && !sourceSha.isEmpty()
                                && sourceSha.equalsIgnoreCase(prevRec.optString("sourceMp4Sha256", "")))
                                ? Math.max(0, prevRec.optInt("attempts", 0)) : 0;
                            int maxAttempts = Sample4FinalVerificationContract.LEGACY_TIMELINE_MAX_AUTO_RECOVERY_ATTEMPTS;

                            if (canAutoRecover && priorAttempts < maxAttempts) {
                                final int nextAttempt = priorAttempts + 1;
                                final String fAction = recoveryAction;
                                final String fSourceSha = sourceSha;
                                final String fTimelineSrc = timelineSrc;
                                final int fFailedCount = failedCount;
                                final java.util.List<Integer> fParts = affectedParts;
                                projectRepository.updateWorkflowArtifacts(id, data -> {
                                    JSONObject cur = data.optJSONObject("finalExportedVideo");
                                    if (cur != null && (fSourceSha.isEmpty() || fSourceSha.equalsIgnoreCase(cur.optString("sha256", "")))) {
                                        JSONObject st = new JSONObject();
                                        st.put("sourceMp4Sha256", fSourceSha);
                                        st.put("attempts", nextAttempt);
                                        st.put("maxAttempts", maxAttempts);
                                        st.put("recoveryAction", fAction);
                                        st.put("timelineSource", fTimelineSrc);
                                        st.put("failedSceneCount", fFailedCount);
                                        st.put("affectedParts", new JSONArray(fParts));
                                        st.put("updatedAtMs", System.currentTimeMillis());
                                        cur.put("v1027RecoveryState", st);
                                        data.put("finalExportedVideo", cur);
                                    }
                                });
                                emitStep9Diagnostic(id, epoch, sink,
                                    "STEP9_AUTO_RECOVERY_PARTS_" + affectedParts + "_ATTEMPT_" + nextAttempt + "_OF_" + maxAttempts,
                                    "Regenerating only affected part(s) " + affectedParts + " [" + recoveryAction + "] ("
                                        + failedCount + " scene(s): " + summary + ")",
                                    "", liveScene[0], totalScenes, verifiedImgs, liveParts[0]);
                                JSONObject repairReport = finalEditor.repairAffectedPartsForFinal(
                                    id, result.resolvedFile, meta, affectedParts, recoveryAction,
                                    () -> editorEpoch.get() != epoch,
                                    action -> {
                                        int sc = parseVerifySceneNumber(action);
                                        if (sc > 0) liveScene[0] = sc;
                                        int vp = parseVerifiedPartsCount(action);
                                        if (vp >= 0) liveParts[0] = vp;
                                        emitStep9Diagnostic(id, epoch, sink, action,
                                            "Selective recovery (" + recoveryAction + ") part(s) " + affectedParts
                                                + " [attempt " + nextAttempt + "/" + maxAttempts + "]", "",
                                            liveScene[0], totalScenes, fixedVerifiedImgs, liveParts[0]);
                                    }
                                );
                                Sample4FinalVerificationContract.ReverifyDecision repairDecision =
                                    Sample4FinalVerificationContract.evaluateStep9ReverifyDecision(repairReport, totalScenes);
                                if (repairDecision.isVerified()) {
                                    liveScene[0] = totalScenes;
                                    art = projectRepository.loadWorkflowArtifacts(id);
                                    verifiedImgs = countVerifiedImages(art);
                                    result = verifyFinalOutputDetailed(projectRepository, artifactVerifier, id);
                                } else {
                                    String detail = "Selective recovery (" + recoveryAction + ", attempt " + nextAttempt + "/" + maxAttempts
                                        + ") did not verify all scenes [" + repairDecision.code + "]: " + repairDecision.detail
                                        + "; old MP4 preserved.";
                                    emitStep9Diagnostic(id, epoch, sink, "STEP9_SELECTIVE_REPAIR_FAILED",
                                        "Review remaining scene defects; original MP4 and valid checkpoints preserved", detail,
                                        liveScene[0], totalScenes, verifiedImgs, liveParts[0]);
                                    return StepOutcome.waitingUser(
                                        detail,
                                        repairDecision.code,
                                        "पुरानी final MP4 और वैध parts सुरक्षित हैं। रिपोर्ट की गई Scenes जाँचें।"
                                    );
                                }
                            } else if (Sample4FinalVerificationContract.REVERIFY_EVIDENCE_INCOMPLETE.equals(decision.status)) {
                                // V1027: Explicit sample/PTS/calibration gap report — NEVER emits NONE and never destroys valid parts!
                                String detail = "In-place scan checked "
                                    + (reverifyReport != null ? reverifyReport.optInt("totalScenesValidated", 0) : 0)
                                    + "/" + totalScenes + " scenes [" + topClass + ", timeline=" + timelineSrc
                                    + ", parts=" + affectedParts + "]: " + decision.detail
                                    + "; existing MP4 preserved without re-render.";
                                emitStep9Diagnostic(id, epoch, sink, "STEP9_REVERIFY_EVIDENCE_INCOMPLETE",
                                    "Sample evidence incomplete; existing MP4 preserved (tap Resume to retry scan)",
                                    detail, liveScene[0], totalScenes, verifiedImgs, liveParts[0]);
                                return StepOutcome.waitingUser(
                                    detail,
                                    topClass,
                                    "पुरानी final MP4 सुरक्षित है। अपूर्ण sample evidence के कारण दोबारा scan के लिए Resume दबाएँ।"
                                );
                            } else if (Sample4FinalVerificationContract.REVERIFY_HALT_SYSTEMIC.equals(decision.status)) {
                                String detail = "Systemic verifier/decoder fault halted without re-render: "
                                    + (reverifyReport != null ? reverifyReport.optInt("totalScenesValidated", 0) : 0)
                                    + "/" + totalScenes + " scenes [" + topClass + ", timeline=" + timelineSrc + "] "
                                    + failedCount + " failed scene(s), parts=" + affectedParts + ": " + decision.detail;
                                emitStep9Diagnostic(id, epoch, sink, "STEP9_REVERIFY_HALTED_SYSTEMIC_" + topClass,
                                    "Halted cleanly due to systemic decoder/color/plane fault; existing MP4 preserved",
                                    detail, liveScene[0], totalScenes, verifiedImgs, liveParts[0]);
                                return StepOutcome.waitingUser(
                                    detail,
                                    topClass,
                                    "Systemic decoder दोष पर सुरक्षित रूप से रोका गया। पुरानी final MP4 सुरक्षित है।"
                                );
                            } else if (canAutoRecover && priorAttempts >= maxAttempts) {
                                String detail = "Automatic selective recovery budget exhausted (" + priorAttempts + "/" + maxAttempts
                                    + ") for current MP4 [" + topClass + ", timeline=" + timelineSrc + "] "
                                    + failedCount + " failed scene(s), parts=" + affectedParts + ": " + summary
                                    + "; old MP4 and valid checkpoints preserved.";
                                emitStep9Diagnostic(id, epoch, sink, "STEP9_AUTO_RECOVERY_BUDGET_EXHAUSTED",
                                    "Automatic recovery limit reached; existing MP4 and valid parts preserved",
                                    detail, liveScene[0], totalScenes, verifiedImgs, liveParts[0]);
                                return StepOutcome.waitingUser(
                                    detail,
                                    "STEP9_AUTO_RECOVERY_BUDGET_EXHAUSTED",
                                    "स्वचालित recovery सीमा पूरी हुई। पुरानी final MP4 और वैध parts सुरक्षित हैं।"
                                );
                            } else {
                                String detail = "In-place scan checked " + (reverifyReport != null ? reverifyReport.optInt("totalScenesValidated", 0) : 0)
                                    + "/" + totalScenes + " scenes [" + topClass + ", timeline=" + timelineSrc + "] "
                                    + failedCount + " failed scene(s), parts=" + affectedParts + ": " + decision.detail;
                                emitStep9Diagnostic(id, epoch, sink, "STEP9_REVERIFY_FAILED_" + topClass,
                                    "Inspect reported verification reason; existing MP4 preserved (no destructive re-render)",
                                    detail, liveScene[0], totalScenes, verifiedImgs, liveParts[0]);
                                return StepOutcome.waitingUser(
                                    detail,
                                    topClass,
                                    "पुरानी final MP4 सुरक्षित है। रिपोर्ट किया गया कारण जाँचें।"
                                );
                            }
                        }
                    } catch (InterruptedException e) {
                        return StepOutcome.waitingUser(
                            "Existing MP4 in-place re-verification paused; original MP4 preserved.",
                            "LOCAL_FINAL_REVERIFY_INTERRUPTED",
                            "Resume दबाएँ।"
                        );
                    } catch (Exception e) {
                        String msg = e.getMessage() != null ? e.getMessage() : result.errorCode;
                        String code = msg.contains(Sample4FinalVerificationContract.CODE_ENCODED_REPORT_INCOMPLETE)
                            ? Sample4FinalVerificationContract.CODE_ENCODED_REPORT_INCOMPLETE
                            : (msg.contains(Sample4FinalVerificationContract.CODE_SCENE_ORDER_INVALID)
                                ? Sample4FinalVerificationContract.CODE_SCENE_ORDER_INVALID
                                : result.errorCode);
                        emitStep9Diagnostic(id, epoch, sink, "STEP9_REVERIFY_FAILED",
                            "Inspect verification failure; existing MP4 preserved", msg,
                            liveScene[0], totalScenes, verifiedImgs, liveParts[0]);
                        return StepOutcome.waitingUser(
                            "Existing MP4 re-verification failed (no re-render performed): " + msg,
                            code,
                            "पुरानी final MP4 सुरक्षित है। समस्या जाँचें या Resume दबाएँ।"
                        );
                    }
                } else if (result.needsFreshRender) {
                    // Only invoke Step 8 when NO MP4 file exists on disk to preserve.
                    emitStep9Diagnostic(id, epoch, sink, "STEP9_MP4_MISSING_STARTING_LOCAL_EDIT",
                        "Final MP4 file missing on disk; rebuilding via Step 8", "", 0, totalScenes, verifiedImgs, liveParts[0]);
                    StepOutcome edit = executeLocalEditor(id, epoch, sink);
                    if (edit.type != StepOutcome.Type.COMPLETED) return edit;
                    art = projectRepository.loadWorkflowArtifacts(id);
                    verifiedImgs = countVerifiedImages(art);
                    result = verifyFinalOutputDetailed(projectRepository, artifactVerifier, id);
                }
            }
        }

        if (result.outcome.type != StepOutcome.Type.COMPLETED) {
            emitStep9Diagnostic(id, epoch, sink, "STEP9_VERIFICATION_BLOCKED_" + result.errorCode,
                "Review reported verification code; existing MP4 preserved",
                result.outcome.detail, liveScene[0], totalScenes, verifiedImgs, liveParts[0]);
            return result.outcome;
        }

        art = projectRepository.loadWorkflowArtifacts(id);
        meta = art == null ? null : art.optJSONObject("finalExportedVideo");
        if (meta == null || !LocalFinalVideoService.SOURCE.equals(meta.optString("source"))) {
            return result.outcome;
        }
        String sha = meta.optString("sha256");
        String name = meta.optString("fileName");
        File file = projectRepository.resolveArtifactFile(id, meta.optString("relativePath"));
        try {
            final int finalVerifiedImgs = verifiedImgs;
            final int finalVerifiedParts = liveParts[0];
            LocalFinalVideoPublisher.PublishVerification published = finalPublisher.publishVerified(
                file, name, sha,
                () -> editorEpoch.get() != epoch,
                action -> emitStep9Diagnostic(id, epoch, sink, action,
                    "Publishing verified MP4 to " + LocalFinalVideoPublisher.FOLDER, "",
                    totalScenes, totalScenes, finalVerifiedImgs, finalVerifiedParts)
            );
            boolean saved = projectRepository.updateWorkflowArtifacts(id, data -> {
                JSONObject cur = data.optJSONObject("finalExportedVideo");
                if (cur == null || !sha.equalsIgnoreCase(cur.optString("sha256"))) {
                    throw new org.json.JSONException("Final data changed");
                }
                cur.put("galleryUri", published.uri)
                    .put("galleryFolder", published.folder)
                    .put("galleryDisplayName", published.displayName)
                    .put("galleryVerified", true)
                    .put("gallerySizeBytes", published.sizeBytes)
                    .put("gallerySha256", published.sha256)
                    .put("galleryPendingCleared", published.isPendingCleared)
                    .put("galleryPlaybackAccessible", published.playbackAccessible)
                    .put("galleryReusedExisting", published.reusedExisting)
                    .put("galleryPublishedAtMs", System.currentTimeMillis())
                    .put("step9Status", "COMPLETED")
                    .put("currentVerificationEngine", JarvisVersionInfo.ENGINE_VERSION)
                    .put("currentVerificationStatus", "VERIFIED")
                    .put("currentVerificationFailureReason", "");
                // Clear obsolete failure / recovery markers only after BOTH verification and Gallery publish succeed.
                cur.remove("lastReverifyReport");
                cur.remove("v1026RecoveryState");
                cur.remove("v1027RecoveryState");
                cur.remove("lastVerificationError");
                cur.remove("lastVerificationErrorCode");
                data.put("finalExportedVideo", cur);
            });
            if (!saved) {
                throw new java.io.IOException(Sample4FinalVerificationContract.CODE_GALLERY_PUBLISH_FAILED
                    + ": Could not save Gallery metadata");
            }
            String modeNote = published.reusedExisting ? " (existing verified entry reused, no duplicate)" : " (newly published & verified)";
            emitStep9Diagnostic(id, epoch, sink,
                published.reusedExisting ? "GALLERY_REUSED_VERIFIED" : "GALLERY_PUBLISHED_VERIFIED",
                "Step 9 complete — video available in " + published.folder + published.displayName,
                "", totalScenes, totalScenes, finalVerifiedImgs, finalVerifiedParts);
            return StepOutcome.completed(result.outcome.detail + " Gallery: " + published.folder + published.displayName + modeNote);
        } catch (Exception e) {
            String errMsg = e.getMessage() != null ? e.getMessage() : "Unknown Gallery error";
            emitStep9Diagnostic(id, epoch, sink, "GALLERY_PUBLISH_FAILED",
                "Tap Resume to retry Gallery publish (verified MP4 preserved)", errMsg,
                totalScenes, totalScenes, verifiedImgs, liveParts[0]);
            return StepOutcome.waitingUser(
                "Final MP4 सुरक्षित व verified है; Gallery export विफल (" + errMsg + ")",
                Sample4FinalVerificationContract.CODE_GALLERY_PUBLISH_FAILED,
                "Resume दबाएँ ताकि बिना re-render के Gallery publish दोबारा प्रयास हो।"
            );
        }
    }

    static StepOutcome verifyFinalOutput(
        ProjectRepository projectRepository,
        ArtifactVerifier artifactVerifier,
        String projectId
    ) {
        return verifyFinalOutputDetailed(projectRepository, artifactVerifier, projectId).outcome;
    }

    static FinalVerificationResult verifyFinalOutputDetailed(
        ProjectRepository projectRepository,
        ArtifactVerifier artifactVerifier,
        String projectId
    ) {
        AudioVerificationResult audioCheck = projectRepository.verifyProjectAudio(projectId);
        if (!audioCheck.verified) {
            return new FinalVerificationResult(
                StepOutcome.waitingUser(
                    "Final Verification चेतावनी: मूल Voice-over audio integrity जाँच विफल (" + audioCheck.detail + ")।",
                    "VOICE_OVER_CHECKSUM_MISMATCH",
                    "कृपया मूल audio और final MP4 video जांचें, फिर Confirm Step दबाएँ।"
                ),
                "VOICE_OVER_CHECKSUM_MISMATCH", false, false, null
            );
        }

        JSONObject artifacts = projectRepository.loadWorkflowArtifacts(projectId);
        JSONObject finalVid = artifacts != null ? artifacts.optJSONObject("finalExportedVideo") : null;
        if (finalVid == null) {
            return new FinalVerificationResult(
                StepOutcome.waitingUser(
                    "Final Output Verification: अभी कोई exported MP4 फ़ाइल सत्यापित नहीं है।",
                    "FINAL_MP4_MISSING",
                    "Resume दबाएँ ताकि JARVIS final MP4 बनाए और verify करे।"
                ),
                "FINAL_MP4_MISSING", false, true, null
            );
        }

        String path = finalVid.optString("relativePath", finalVid.optString("filePath", ""));
        String expectedSha = finalVid.optString("sha256", "");
        long expectedVoMs = finalVid.optLong("voiceOverDurationMs", finalVid.optLong("narrationDurationMs", 0L));
        if (expectedVoMs <= 0L) {
            JSONObject sync = artifacts.optJSONObject("sample4VoiceOverSync");
            if (sync != null && sync.optBoolean("usedAcousticAnalysis", false)) {
                expectedVoMs = sync.optLong("totalDurationMs", 0L);
            }
        }
        File resolved = projectRepository.resolveArtifactFile(projectId, path);
        ArtifactCheckResult videoCheck = artifactVerifier.verifyFinalSample4Mp4Output(resolved, expectedSha, expectedVoMs);
        boolean mp4FileExists = resolved != null && resolved.isFile();
        if (mp4FileExists && ("SHA256_MISMATCH".equals(videoCheck.status)
            || (!expectedSha.isEmpty() && !videoCheck.sha256.isEmpty()
                && !expectedSha.equalsIgnoreCase(videoCheck.sha256)))) {
            String actualHint = !videoCheck.sha256.isEmpty() ? shortSha(videoCheck.sha256) : "mismatch";
            return new FinalVerificationResult(
                StepOutcome.waitingUser(
                    "Final MP4 SHA-256 mismatch: expected=" + shortSha(expectedSha)
                        + " actual=" + actualHint,
                    Sample4FinalVerificationContract.CODE_FINAL_MP4_HASH_MISMATCH,
                    "मौजूदा MP4 को overwrite नहीं किया गया। कृपया फ़ाइल integrity जाँचें।"
                ),
                Sample4FinalVerificationContract.CODE_FINAL_MP4_HASH_MISMATCH, false, false, resolved
            );
        }

        Sample4FinalVerificationContract.VisualContractVerdict pendingContract = null;
        String renderMode = finalVid.optString("renderMode", "");
        if (LocalFinalVideoService.SOURCE.equals(finalVid.optString("source"))) {
            if (!mp4FileExists && !videoCheck.verified) {
                return new FinalVerificationResult(
                    StepOutcome.waitingUser(
                        "Final MP4 file missing on disk: " + path,
                        "FINAL_MP4_MISSING",
                        "Resume दबाएँ ताकि JARVIS final MP4 दोबारा बनाए।"
                    ),
                    "FINAL_MP4_MISSING", false, true, resolved
                );
            }
            if (expectedSha.length() != 64) {
                return new FinalVerificationResult(
                    StepOutcome.waitingUser(
                        "Final MP4 metadata SHA-256 invalid.",
                        Sample4FinalVerificationContract.CODE_FINAL_MP4_HASH_MISMATCH,
                        "कृपया final MP4 metadata जाँचें।"
                    ),
                    Sample4FinalVerificationContract.CODE_FINAL_MP4_HASH_MISMATCH, false, false, resolved
                );
            }
            ProjectResult p = projectRepository.loadProject(projectId);
            if (!p.ok || p.project == null
                || finalVid.optString("inputSignature").isEmpty()
                || !LocalFinalVideoService.outputSignature(p.project, artifacts, finalVid)
                    .equals(finalVid.optString("inputSignature"))
                || !audioCheck.actualSha256.equalsIgnoreCase(finalVid.optString("originalVoiceOverSha256"))) {
                return new FinalVerificationResult(
                    StepOutcome.waitingUser(
                        "Local Final verification: input signature or original voice-over SHA-256 mismatch.",
                        Sample4FinalVerificationContract.CODE_INPUT_SIGNATURE_MISMATCH,
                        "Project inputs बदल गए हैं; मौजूदा MP4 को सुरक्षित रखा गया है।"
                    ),
                    Sample4FinalVerificationContract.CODE_INPUT_SIGNATURE_MISMATCH, false, false, resolved
                );
            }
            try {
                LocalFinalVideoService.verify(artifactVerifier, resolved, expectedSha,
                    finalVid.optLong("narrationDurationMs", 0L));
            } catch (java.io.IOException e) {
                String msg = e.getMessage() != null ? e.getMessage() : "MP4 validation failed";
                return new FinalVerificationResult(
                    StepOutcome.waitingUser(
                        "Local Final verification: " + msg,
                        "FINAL_MP4_VERIFICATION_FAILED",
                        "मौजूदा MP4 सुरक्षित है; resolution/duration/audio/SHA जाँचें।"
                    ),
                    "FINAL_MP4_VERIFICATION_FAILED", false, false, resolved
                );
            }

            if (Sample4PagePlan.isNativeMode(renderMode)) {
                JSONArray images = artifacts.optJSONArray("generatedImages");
                if (images == null || images.length() == 0) {
                    return new FinalVerificationResult(
                        StepOutcome.waitingUser(
                            "Sample 4 source artwork missing.",
                            Sample4FinalVerificationContract.CODE_SOURCE_ARTWORK_CHANGED,
                            "Original generated images की जाँच करें।"
                        ),
                        Sample4FinalVerificationContract.CODE_SOURCE_ARTWORK_CHANGED, false, false, resolved
                    );
                }
                if (!Sample4FinalVerificationContract.validateSceneOrder(artifacts, images.length())) {
                    return new FinalVerificationResult(
                        StepOutcome.waitingUser(
                            "Scene IDs or contiguous scene order invalid for " + images.length() + " scenes.",
                            Sample4FinalVerificationContract.CODE_SCENE_ORDER_INVALID,
                            "Project scene order की जाँच करें।"
                        ),
                        Sample4FinalVerificationContract.CODE_SCENE_ORDER_INVALID, false, false, resolved
                    );
                }
                for (int i = 0; i < images.length(); i++) {
                    JSONObject image = images.optJSONObject(i);
                    if (image == null || !artifactVerifier.verifyImageFile(
                        projectRepository.resolveArtifactFile(projectId, image.optString("relativePath")),
                        image.optString("sha256")).verified) {
                        return new FinalVerificationResult(
                            StepOutcome.waitingUser(
                                "Sample 4 source artwork hash mismatch at Scene " + (i + 1) + ".",
                                Sample4FinalVerificationContract.CODE_SOURCE_ARTWORK_CHANGED,
                                "Source image बदल गई है; मौजूदा MP4 सुरक्षित रखा गया है।"
                            ),
                            Sample4FinalVerificationContract.CODE_SOURCE_ARTWORK_CHANGED, false, false, resolved
                        );
                    }
                }

                boolean v4 = Sample4PagePlan.isSketchMode(renderMode);
                boolean textVerified = v4
                    ? "NATIVE_SCRIPT_KEY_PHRASES".equals(finalVid.optString("visualTextSource"))
                        && validSketchTextEvidence(finalVid, images)
                    : "NATIVE_EXACT_SCRIPT".equals(finalVid.optString("visualTextSource"))
                        && validArtworkRecovery(finalVid, images);

                pendingContract = Sample4FinalVerificationContract.evaluateVisualContract(
                    finalVid, textVerified, images.length());
                if (!pendingContract.valid) {
                    String action = pendingContract.needsReverifyExistingMp4
                        ? "Resume दबाएँ — मौजूदा MP4 को बिना re-render किए re-verify किया जाएगा।"
                        : "Text/OCR evidence जाँचें; मौजूदा MP4 सुरक्षित है।";
                    return new FinalVerificationResult(
                        StepOutcome.waitingUser(
                            "Local Final verification (" + pendingContract.errorCode + "): " + pendingContract.detail,
                            pendingContract.errorCode,
                            action
                        ),
                        pendingContract.errorCode,
                        pendingContract.needsReverifyExistingMp4,
                        false,
                        resolved
                    );
                }
            }
        }

        if (!videoCheck.verified) {
            return new FinalVerificationResult(
                StepOutcome.waitingUser(
                    "Final MP4 Verification विफल: " + videoCheck.detail,
                    "FINAL_MP4_VERIFICATION_FAILED",
                    "कृपया valid audio track वाली 1080p MP4 फ़ाइल '🎬 Import Final MP4' से दोबारा चुनें।"
                ),
                "FINAL_MP4_VERIFICATION_FAILED", false, false, resolved
            );
        }
        if (finalVid.has("sample4Profile") || finalVid.optBoolean("autoRendered", false)) {
            int sfxPct = finalVid.optInt("sfxVolumePercent", -1);
            boolean bgmAllowed = finalVid.optBoolean("backgroundMusicAllowed", true);
            JSONObject bgmReport = finalVid.optJSONObject("sceneBackgroundMusic");
            boolean bgmValid = bgmAllowed
                ? AndroidSceneBackgroundMusic.validReport(bgmReport, finalVid.optJSONArray("sceneTimeline"))
                : bgmReport == null || !bgmReport.optBoolean("applied", false);
            boolean voUnchanged = finalVid.optBoolean("voiceOverUnchanged", false);
            boolean orderOk = finalVid.optBoolean("sceneOrderVerified", false);
            if (sfxPct != Math.round(Sample4StyleProfile.SFX_VOLUME_RATIO * 100f)
                || !bgmValid
                || !voUnchanged
                || !orderOk) {
                return new FinalVerificationResult(
                    StepOutcome.waitingUser(
                        "Sample 4 Verification विफल: sfx=" + sfxPct + "%, bgm=" + bgmAllowed
                            + ", voUnchanged=" + voUnchanged + ", orderOk=" + orderOk,
                        Sample4FinalVerificationContract.CODE_METADATA_INVALID,
                        "कृपया Sample 4 profile (15% SFX, सत्यापित BGM या बिना BGM, मूल Hindi VO सुरक्षित, सही scene order) के साथ final MP4 दोबारा render करें।"
                    ),
                    Sample4FinalVerificationContract.CODE_METADATA_INVALID, false, false, resolved
                );
            }
        }

        final Sample4FinalVerificationContract.VisualContractVerdict contractToMigrate = pendingContract;
        boolean persisted = projectRepository.updateWorkflowArtifacts(projectId, art -> {
            JSONObject updatedMeta = art.optJSONObject("finalExportedVideo");
            if (updatedMeta == null) {
                updatedMeta = new JSONObject();
            }
            if (contractToMigrate != null && contractToMigrate.needsMetadataMigration) {
                Sample4FinalVerificationContract.applyVerifiedContractMigration(
                    updatedMeta, contractToMigrate.validatedReport, renderMode);
            }
            updatedMeta.put("verified", true);
            updatedMeta.put("status", videoCheck.status);
            updatedMeta.put("sizeBytes", videoCheck.sizeBytes);
            updatedMeta.put("sha256", videoCheck.sha256);
            updatedMeta.put("width", videoCheck.width);
            updatedMeta.put("height", videoCheck.height);
            updatedMeta.put("durationMs", videoCheck.durationMs);
            updatedMeta.put("hasVideoTrack", videoCheck.hasVideoTrack);
            updatedMeta.put("hasAudioTrack", videoCheck.hasAudioTrack);
            updatedMeta.put("mimeType", videoCheck.mimeType);
            updatedMeta.put("verifiedAtMs", System.currentTimeMillis());
            art.put("finalExportedVideo", updatedMeta);
        });

        if (!persisted) {
            return new FinalVerificationResult(
                StepOutcome.retryableError("Final verification metadata not saved"),
                "METADATA_SAVE_FAILED", false, false, resolved
            );
        }
        String migrationNote = (contractToMigrate != null && contractToMigrate.needsMetadataMigration)
            ? " [metadata migrated to V1027 contract; MP4 untouched]"
            : "";
        return new FinalVerificationResult(
            StepOutcome.completed(
                String.format(
                    Locale.US,
                    "Final MP4 verified (%dx%d, %.1fs, audio=%s, sha256=%s) + original voice-over SHA-256 intact%s.",
                    videoCheck.width,
                    videoCheck.height,
                    videoCheck.durationMs / 1000.0,
                    videoCheck.hasAudioTrack ? "present" : "missing",
                    shortSha(videoCheck.sha256),
                    migrationNote
                )
            ),
            Sample4FinalVerificationContract.CODE_OK, false, false, resolved
        );
    }

    /**
     * Checks inspected non-sensitive UI element previews for login, CAPTCHA, or human-check prompts.
     */
    public static boolean containsLoginOrCaptchaIndicator(JSONArray elements) {
        if (elements == null || elements.length() == 0) {
            return false;
        }
        for (int i = 0; i < elements.length(); i++) {
            JSONObject obj = elements.optJSONObject(i);
            if (obj == null) {
                continue;
            }
            String combined = (
                obj.optString("text", "") + " "
                    + obj.optString("contentDesc", "") + " "
                    + obj.optString("viewId", "")
            ).toLowerCase(Locale.ROOT);
            if (combined.contains("captcha")
                || combined.contains("verify you are human")
                || combined.contains("human verification")
                || combined.contains("cloudflare")
                || combined.contains("sign in")
                || combined.contains("log in")
                || combined.contains("two-factor")
                || combined.contains("2-step verification")) {
                return true;
            }
        }
        return false;
    }

    private static String shortSha(String hex) {
        if (hex == null || hex.length() < 12) {
            return hex != null ? hex : "";
        }
        return hex.substring(0, 12) + "…";
    }
}





