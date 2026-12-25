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
            boolean active = WhatsAppCloneSceneAssist.isRunning();
            String launchFailure = "";
            String launchDetail = "";
            if (!active) {
                boolean started = JarvisAccessibilityService.startCloneSceneAssist(projectId, sceneNumber, prompt);
                active = started;
                if (!started) {
                    launchFailure = "ACCESSIBILITY_SERVICE_UNAVAILABLE";
                    launchDetail = "Accessibility Service unavailable or another Clone session is already running. Enable JARVIS Accessibility and press Resume.";
                }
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
            StringBuilder trace = new StringBuilder();
            JSONArray stages = res != null ? res.optJSONArray("stages") : null;
            if (stages != null) {
                for (int i = 0; i < stages.length(); i++) {
                    if (i > 0) trace.append(" > ");
                    trace.append(stages.optString(i, ""));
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
                trace.toString()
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

    private StepOutcome executeLocalFinalVerification(String id,long epoch,DiagnosticsSink sink){
        JSONObject art=projectRepository.loadWorkflowArtifacts(id);
        JSONObject meta=art==null?null:art.optJSONObject("finalExportedVideo");
        // Upgrade an old Step 9 awaiting its manual export; regenerate invalid local outputs on Resume.
        if(meta==null||LocalFinalVideoService.SOURCE.equals(meta.optString("source"))){
            StepOutcome edit=executeLocalEditor(id,epoch,sink);
            if(edit.type!=StepOutcome.Type.COMPLETED)return edit;
        }
        StepOutcome result=verifyFinalOutput(projectRepository,artifactVerifier,id);
        if(result.type!=StepOutcome.Type.COMPLETED)return result;
        art=projectRepository.loadWorkflowArtifacts(id);meta=art==null?null:art.optJSONObject("finalExportedVideo");
        if(meta==null||!LocalFinalVideoService.SOURCE.equals(meta.optString("source")))return result;
        String sha=meta.optString("sha256"),name=meta.optString("fileName");
        File file=projectRepository.resolveArtifactFile(id,meta.optString("relativePath"));
        try{
            String uri=finalPublisher.publish(file,name,sha,()->editorEpoch.get()!=epoch);
            boolean saved=projectRepository.updateWorkflowArtifacts(id,data->{
                JSONObject cur=data.optJSONObject("finalExportedVideo");
                if(cur==null||!sha.equals(cur.optString("sha256")))throw new org.json.JSONException("Final data changed");
                cur.put("galleryUri",uri).put("galleryFolder",LocalFinalVideoPublisher.FOLDER).put("galleryVerified",true);
                data.put("finalExportedVideo",cur);
            });
            if(!saved)throw new java.io.IOException("Could not save Gallery metadata");
            return StepOutcome.completed(result.detail+" Gallery: "+LocalFinalVideoPublisher.FOLDER+name);
        }catch(Exception e){
            return StepOutcome.waitingUser("Final MP4 सुरक्षित है; Gallery export: "+e.getMessage(),"LOCAL_FINAL_PUBLISH_FAILED","Resume दबाएँ।");
        }
    }

    static StepOutcome verifyFinalOutput(
        ProjectRepository projectRepository,
        ArtifactVerifier artifactVerifier,
        String projectId
    ) {
        AudioVerificationResult audioCheck = projectRepository.verifyProjectAudio(projectId);
        if (!audioCheck.verified) {
            return StepOutcome.waitingUser(
                "Final Verification चेतावनी: मूल Voice-over audio integrity जाँच विफल (" + audioCheck.detail + ")।",
                "VOICE_OVER_CHECKSUM_MISMATCH",
                "कृपया मूल audio और final MP4 video जांचें, फिर Confirm Step दबाएँ।"
            );
        }

        JSONObject artifacts = projectRepository.loadWorkflowArtifacts(projectId);
        JSONObject finalVid = artifacts != null ? artifacts.optJSONObject("finalExportedVideo") : null;
        if (finalVid == null) {
            return StepOutcome.waitingUser(
                "Final Output Verification: अभी कोई exported MP4 फ़ाइल सत्यापित नहीं है।",
                "FINAL_MP4_MISSING",
                "Resume दबाएँ ताकि JARVIS final MP4 बनाए और verify करे।"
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
        if(LocalFinalVideoService.SOURCE.equals(finalVid.optString("source"))){
            try{
                ProjectResult p=projectRepository.loadProject(projectId);
                if(!p.ok||p.project==null||expectedSha.length()!=64
                    ||finalVid.optString("inputSignature").isEmpty()
                    ||!LocalFinalVideoService.outputSignature(p.project,artifacts,finalVid).equals(finalVid.optString("inputSignature"))
                    ||!audioCheck.actualSha256.equalsIgnoreCase(finalVid.optString("originalVoiceOverSha256")))
                    throw new java.io.IOException("Local output inputs changed");
                LocalFinalVideoService.verify(artifactVerifier,resolved,expectedSha,finalVid.optLong("narrationDurationMs",0));
                if(Sample4PagePlan.isNativeMode(finalVid.optString("renderMode"))){
                    boolean v4=Sample4PagePlan.isSketchMode(finalVid.optString("renderMode"));
                    boolean textVerified=v4?"NATIVE_SCRIPT_KEY_PHRASES".equals(finalVid.optString("visualTextSource"))
                        &&validSketchTextEvidence(finalVid,artifacts.optJSONArray("generatedImages"))
                        :"NATIVE_EXACT_SCRIPT".equals(finalVid.optString("visualTextSource"))
                        &&validArtworkRecovery(finalVid,artifacts.optJSONArray("generatedImages"));
                    String visualCheck=(Sample4PagePlan.MODE.equals(finalVid.optString("renderMode"))||"SAMPLE4_NATIVE_SKETCH_V16".equals(finalVid.optString("renderMode"))||"SAMPLE4_NATIVE_SKETCH_V15".equals(finalVid.optString("renderMode"))||"SAMPLE4_NATIVE_SKETCH_V14".equals(finalVid.optString("renderMode"))||"SAMPLE4_NATIVE_SKETCH_V13".equals(finalVid.optString("renderMode")))
                        ?"BLANK_TAIL_EVERY_SCENE_AND_EARLY_MID_LATE_VISIBLE_SCENES"
                        :("SAMPLE4_NATIVE_SKETCH_V12".equals(finalVid.optString("renderMode"))||"SAMPLE4_NATIVE_SKETCH_V9".equals(finalVid.optString("renderMode"))||"SAMPLE4_NATIVE_SKETCH_V10".equals(finalVid.optString("renderMode"))||"SAMPLE4_NATIVE_SKETCH_V11".equals(finalVid.optString("renderMode")))
                        ?"BLANK_START_END_AND_EARLY_MID_LATE_VISIBLE_SCENES":"BLANK_START_END_AND_VISIBLE_SCENES";
                    if(!textVerified||!visualCheck.equals(finalVid.optString("encodedVisualCheck")))
                        throw new java.io.IOException("Sample 4 visual verification missing");
                    JSONArray images=artifacts.optJSONArray("generatedImages");
                    if(images==null)throw new java.io.IOException("Sample 4 artwork missing");
                    for(int i=0;i<images.length();i++){
                        JSONObject image=images.optJSONObject(i);
                        if(image==null||!artifactVerifier.verifyImageFile(projectRepository.resolveArtifactFile(projectId,image.optString("relativePath")),image.optString("sha256")).verified)
                            throw new java.io.IOException("Sample 4 source artwork changed");
                    }
                }
            }catch(java.io.IOException e){
                return StepOutcome.waitingUser("Local Final verification: "+e.getMessage(),"LOCAL_FINAL_STALE_OR_INVALID","Resume दबाएँ।");
            }
        }
        if (!videoCheck.verified) {
            return StepOutcome.waitingUser(
                "Final MP4 Verification विफल: " + videoCheck.detail,
                "FINAL_MP4_VERIFICATION_FAILED",
                "कृपया valid audio track वाली 1080p MP4 फ़ाइल '🎬 Import Final MP4' से दोबारा चुनें।"
            );
        }
        if (finalVid.has("sample4Profile") || finalVid.optBoolean("autoRendered", false)) {
            int sfxPct = finalVid.optInt("sfxVolumePercent", -1);
            boolean bgmAllowed = finalVid.optBoolean("backgroundMusicAllowed", true);
            boolean voUnchanged = finalVid.optBoolean("voiceOverUnchanged", false);
            boolean orderOk = finalVid.optBoolean("sceneOrderVerified", false);
            if (sfxPct != Math.round(Sample4StyleProfile.SFX_VOLUME_RATIO * 100f)
                || bgmAllowed
                || !voUnchanged
                || !orderOk) {
                return StepOutcome.waitingUser(
                    "Sample 4 Verification विफल: sfx=" + sfxPct + "%, bgm=" + bgmAllowed
                        + ", voUnchanged=" + voUnchanged + ", orderOk=" + orderOk,
                    "SAMPLE_4_METADATA_VERIFICATION_FAILED",
                    "कृपया Sample 4 profile (15% SFX, नो BGM, मूल Hindi VO सुरक्षित, सही scene order) के साथ final MP4 दोबारा render करें।"
                );
            }
        }

        boolean persisted=projectRepository.updateWorkflowArtifacts(projectId, art -> {
            JSONObject updatedMeta = art.optJSONObject("finalExportedVideo");
            if (updatedMeta == null) {
                updatedMeta = new JSONObject();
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

        if(!persisted)return StepOutcome.retryableError("Final verification metadata not saved");
        return StepOutcome.completed(
            String.format(
                Locale.US,
                "Final MP4 verified (%dx%d, %.1fs, audio=%s, sha256=%s) + original voice-over SHA-256 intact.",
                videoCheck.width,
                videoCheck.height,
                videoCheck.durationMs / 1000.0,
                videoCheck.hasAudioTrack ? "present" : "missing",
                shortSha(videoCheck.sha256)
            )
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





