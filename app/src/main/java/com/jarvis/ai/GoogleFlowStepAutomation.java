package com.jarvis.ai;

import android.content.Context;
import android.net.Uri;
import java.io.IOException;
import com.jarvis.ai.ArtifactVerifier.ArtifactCheckResult;
import com.jarvis.ai.AutomationDriver.ActionOutcome;
import com.jarvis.ai.AutomationDriver.UiElementInfo;
import com.jarvis.ai.TaskModels.StepOutcome;
import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.HashSet;
import java.util.Set;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Phase 2 Step 7 Google Flow automation handler.
 * It enters one scene's animation prompt at a time and does not complete until every
 * scene clip is imported in order and its file and SHA-256 have been verified.
 * Google Flow's existing duration setting is left untouched; clip duration is not checked.
 */
public class GoogleFlowStepAutomation {

    public static final String GOOGLE_FLOW_URL = "https://labs.google/fx/tools/flow";
    private static final long FOREGROUND_TIMEOUT_MS = 8000L;

    private final ProjectRepository projectRepository;
    private final AutomationDriver driver;
    private final ArtifactVerifier artifactVerifier;
    private final long foregroundTimeoutMs;
    private final GoogleFlowImageHandoff imageHandoff;
    private final GoogleFlowClipImportService clipImportService;

    public GoogleFlowStepAutomation(
        ProjectRepository projectRepository,
        AutomationDriver driver,
        ArtifactVerifier artifactVerifier
    ) {
        this(projectRepository, driver, artifactVerifier, FOREGROUND_TIMEOUT_MS);
    }

    public GoogleFlowStepAutomation(
        ProjectRepository projectRepository,
        AutomationDriver driver,
        ArtifactVerifier artifactVerifier,
        long foregroundTimeoutMs
    ) {
        this.projectRepository = projectRepository;
        this.driver = driver;
        this.artifactVerifier = artifactVerifier;
        this.foregroundTimeoutMs = foregroundTimeoutMs;
        this.imageHandoff = null;
        this.clipImportService = null;
    }

    /** Production constructor: prepares the exact verified scene image for Flow's picker. */
    public GoogleFlowStepAutomation(
        Context context,
        ProjectRepository projectRepository,
        AutomationDriver driver,
        ArtifactVerifier artifactVerifier
    ) {
        if (context == null) throw new IllegalArgumentException("Context is required.");
        this.projectRepository = projectRepository;
        this.driver = driver;
        this.artifactVerifier = artifactVerifier;
        this.foregroundTimeoutMs = FOREGROUND_TIMEOUT_MS;
        this.imageHandoff = new GoogleFlowImageHandoff(context);
        this.clipImportService = new GoogleFlowClipImportService(context, projectRepository);
    }

    public StepOutcome execute(String projectId) {
        JSONObject artifacts = projectRepository.loadWorkflowArtifacts(projectId);
        if (artifacts == null) {
            return StepOutcome.waitingUser(
                "Google Flow Video Generation: पहले के workflow artifacts उपलब्ध नहीं हैं।",
                "WORKFLOW_ARTIFACTS_MISSING",
                "पहले Steps 4–6 पूरे करें।"
            );
        }

        List<String> animationPrompts = readSavedAnimationPrompts(artifacts);
        if (animationPrompts.isEmpty()) {
            return StepOutcome.waitingUser(
                "Google Flow Video Generation: verified Animation Prompts उपलब्ध नहीं हैं।",
                "MISSING_ANIMATION_PROMPTS",
                "पहले Step 5 (ChatGPT Animation Prompts) पूरा करें।"
            );
        }
        if (!artifacts.optBoolean("chatgptAnimationPromptsVerified", false)) {
            return StepOutcome.waitingUser(
                "Google Flow Video Generation: सभी scene-specific Animation Prompts verify नहीं हुए हैं।",
                "ANIMATION_PROMPTS_INCOMPLETE",
                "पहले ChatGPT Step 5 के सभी scenes पूरे करें।"
            );
        }

        JSONArray images = artifacts.optJSONArray("generatedImages");
        if (images == null || images.length() < animationPrompts.size()) {
            return StepOutcome.waitingUser(
                "Google Flow Video Generation: " + animationPrompts.size()
                    + " scenes के matching verified Meta AI images अभी उपलब्ध नहीं हैं।",
                "MISSING_SOURCE_IMAGES",
                "हर Scene की एक matching Meta AI image JARVIS में Import करें।"
            );
        }

        ClipVerificationSummary clipSummary = verifyPersistedClips(
            projectId, artifacts, animationPrompts
        );
        if (clipSummary.failureDetail != null && !clipSummary.failureDetail.isEmpty()) {
            return StepOutcome.waitingUser(
                "Google Flow Clip Verification विफल: " + clipSummary.failureDetail,
                "CLIP_ARTIFACT_VERIFICATION_FAILED",
                "गलत/अधूरे clips हटाकर सही Scene order में valid video files Import करें।"
            );
        }
        if (clipSummary.verifiedCount > animationPrompts.size()) {
            return StepOutcome.waitingUser(
                "Google Flow में अपेक्षित scenes से अधिक clips सेव हैं।",
                "CLIP_COUNT_MISMATCH",
                "Project के clip imports की जाँच करें।"
            );
        }
        if (clipSummary.verifiedCount == animationPrompts.size() && clipSummary.allValid) {
            return StepOutcome.completed(
                "सभी " + clipSummary.verifiedCount + "/" + animationPrompts.size()
                    + " Google Flow clips scene order और SHA-256 के साथ verified हैं।"
            );
        }

        final int nextPromptIndex = clipSummary.verifiedCount;
        String imageFailure = verifySceneImage(projectId, images, nextPromptIndex);
        if (!imageFailure.isEmpty()) {
            return StepOutcome.waitingUser(
                "Google Flow: Scene " + (nextPromptIndex + 1)
                    + " की matching Meta AI image verify नहीं हुई: " + imageFailure,
                "SCENE_IMAGE_NOT_VERIFIED",
                "Meta AI से इसी Scene की image JARVIS Project में दोबारा Import करें। गलत Scene की image Flow में attach नहीं होगी।"
            );
        }

        // Publish a copy with a deterministic scene filename so the Flow picker
        // can select the correct source without moving the original project file.
        if (imageHandoff != null) {
            try {
                JSONObject imageEntry = images.optJSONObject(nextPromptIndex);
                String imagePath = imageEntry.optString("relativePath",
                    imageEntry.optString("filePath", ""));
                File verifiedImage = projectRepository.resolveArtifactFile(projectId, imagePath);
                Uri pickerUri = imageHandoff.publishSceneImage(verifiedImage, nextPromptIndex + 1);
                final String pickerUriString = pickerUri.toString();
                final int scene = nextPromptIndex + 1;
                boolean recorded = projectRepository.updateWorkflowArtifacts(projectId, data -> {
                    data.put("googleFlowPickerImageScene", scene);
                    data.put("googleFlowPickerImageUri", pickerUriString);
                    data.put("googleFlowPickerImageName",
                        String.format(java.util.Locale.US, "JARVIS_Flow_Scene_%04d", scene));
                });
                if (!recorded) {
                    return StepOutcome.waitingUser(
                        "Scene image Flow picker के लिए तैयार हुई, लेकिन handoff metadata save नहीं हुआ।",
                        "FLOW_IMAGE_HANDOFF_METADATA_FAILED",
                        "Project metadata ठीक करके फिर Resume करें।"
                    );
                }
            } catch (IOException | SecurityException e) {
                return StepOutcome.waitingUser(
                    "Scene " + (nextPromptIndex + 1) + " की verified image Flow picker में publish नहीं हो सकी।",
                    "FLOW_IMAGE_HANDOFF_FAILED",
                    "Android Photos/Media permission जाँचें और फिर Resume करें।"
                );
            }
        }
        if (!driver.isAccessibilityRegistered() || !driver.isAccessibilityConnected()) {
            return StepOutcome.waitingUser(
                "Google Flow Video Generation: Accessibility उपलब्ध नहीं है।",
                "ACCESSIBILITY_UNAVAILABLE",
                "JARVIS Accessibility Service को Android Settings में enable करें; Chrome fallback नहीं होगा। Scene "
                    + (nextPromptIndex + 1) + " की image और prompt तभी automate होंगे।"
            );
        }

        boolean launched = driver.launchApp("google_flow");
        if (!launched) {
            return StepOutcome.waitingUser(
                "Google Flow app/website खोला नहीं जा सका।",
                "GOOGLE_FLOW_LAUNCH_FAILED",
                "Google Flow का supported app/package इस फोन में उपलब्ध नहीं है। JARVIS Chrome fallback नहीं करेगा। Google Flow को सही app environment में उपलब्ध कराएँ, फिर Resume करें।"
            );
        }

        ActionOutcome fg = driver.waitForForeground("google_flow", foregroundTimeoutMs);
        if (!fg.ok) {
            return StepOutcome.waitingUser(
                "Google Flow native app समय पर foreground में नहीं आया (" + fg.detail + ")।",
                "GOOGLE_FLOW_FOREGROUND_TIMEOUT",
                "Google Flow native app में Login/CAPTCHA पूरा करें; फिर JARVIS में Confirm Step दबाएँ।"
            );
        }

        // Hard fail closed: a successful launch result is not enough. Every
        // subsequent Flow action is permitted only while the exact native Flow
        // package is the foreground window. Chrome and all browser wrappers are rejected.
        if (!JarvisAccessibilityService.PKG_GOOGLE_FLOW.equals(fg.targetPackage)) {
            return StepOutcome.waitingUser(
                "Google Flow का native app foreground में verify नहीं हुआ ("
                    + fg.targetPackage + ")।",
                "GOOGLE_FLOW_NATIVE_APP_REQUIRED",
                "केवल Google Flow native app खोलें। Chrome/browser में कोई कार्रवाई नहीं होगी।"
            );
        }

        if (UiCheckHelper.containsLoginOrCaptcha(fg.elements)) {
            return StepOutcome.waitingUser(
                "Google Flow में Google Login / CAPTCHA सत्यापन दिखाई दिया।",
                "LOGIN_OR_CAPTCHA_REQUIRED",
                "Google Flow app में Login/CAPTCHA पूरा करें, फिर Scene "
                    + (nextPromptIndex + 1) + " का clip generate करके Import करें।"
            );
        }

        String err = UiCheckHelper.detectBlockingErrorText(fg.elements);
        if (!err.isEmpty()) {
            return StepOutcome.waitingUser(
                "Google Flow स्क्रीन पर त्रुटि दिखी: " + err,
                "GOOGLE_FLOW_ERROR_DETECTED",
                "त्रुटि ठीक करके Scene " + (nextPromptIndex + 1)
                    + " का clip बनाएं और JARVIS में Import करें।"
            );
        }

        // Flow Projects home exposes "New" (not "Create"). New opens an empty
        // project; that project then exposes its own "Create" action. Handle both
        // observed navigation layers, re-inspecting and verifying the native package
        // after every tap. If New opens the composer directly, skip the second tap.
        if (UiCheckHelper.findPromptInputField(fg.elements) == null) {
            UiElementInfo newAction = UiCheckHelper.findExactAction(fg.elements, "New");
            if (newAction != null) {
                ActionOutcome newClicked = driver.click(
                    newAction.viewId, newAction.contentDesc, newAction.text, "google_flow"
                );
                if (!newClicked.ok) {
                    return flowWait("FLOW_NEW_PROJECT_OPEN_FAILED",
                        "Google Flow का New project action नहीं खुला।",
                        "Projects screen पर New दबाकर Resume करें।");
                }
                fg = driver.inspectScreen("google_flow");
                if (!fg.ok || !JarvisAccessibilityService.PKG_GOOGLE_FLOW.equals(fg.targetPackage)) {
                    return flowWait("FLOW_NEW_PROJECT_SCREEN_UNVERIFIED",
                        "New के बाद Flow की अगली screen verify नहीं हुई।",
                        "Flow के नए project screen पर लौटकर Resume करें।");
                }
            }
        }

        // Empty project screen exposes "Create"; this opens the actual composer.
        if (UiCheckHelper.findPromptInputField(fg.elements) == null) {
            UiElementInfo createAction = UiCheckHelper.findExactAction(fg.elements, "Create");
            if (createAction != null) {
                ActionOutcome createClicked = driver.click(
                    createAction.viewId, createAction.contentDesc, createAction.text, "google_flow"
                );
                if (!createClicked.ok) {
                    return flowWait("FLOW_CREATE_OPEN_FAILED",
                        "Google Flow का Create screen नहीं खुला।",
                        "Empty project screen पर Create दबाकर Resume करें।");
                }
                fg = driver.inspectScreen("google_flow");
                if (!fg.ok || !JarvisAccessibilityService.PKG_GOOGLE_FLOW.equals(fg.targetPackage)) {
                    return flowWait("FLOW_CREATE_SCREEN_UNVERIFIED",
                        "Create के बाद Flow की अगली screen verify नहीं हुई।",
                        "Flow में Video creation screen खोलकर Resume करें।");
                }
            }
        }

        // Explicitly choose Video mode using the observed RadioButton label.
        UiElementInfo videoMode = UiCheckHelper.findExactAction(fg.elements, "Video");
        if (videoMode != null && "android.widget.RadioButton".equals(videoMode.className)) {
            ActionOutcome selectedVideo = driver.click(
                videoMode.viewId, videoMode.contentDesc, videoMode.text, "google_flow"
            );
            if (!selectedVideo.ok) {
                return flowWait("FLOW_VIDEO_MODE_SELECT_FAILED",
                    "Google Flow में Video mode select नहीं हुआ।", "Video mode चुनकर Resume करें।");
            }
            fg = driver.inspectScreen("google_flow");
            if (!fg.ok || !JarvisAccessibilityService.PKG_GOOGLE_FLOW.equals(fg.targetPackage)) {
                return flowWait("FLOW_VIDEO_MODE_SCREEN_UNVERIFIED",
                    "Video mode के बाद Flow screen verify नहीं हुई।", "Video composer पर लौटकर Resume करें।");
            }
        }

        if (UiCheckHelper.findPromptInputField(fg.elements) == null) {
            return flowWait("FLOW_VIDEO_COMPOSER_NOT_FOUND",
                "Google Flow का Video composer अभी उपलब्ध नहीं है।",
                "Create > Video screen खोलें; JARVIS गलत screen पर prompt या Generate नहीं दबाएगा।");
        }

        String flowStage = artifacts.optString("googleFlowStage", "");
        int stagedScene = artifacts.optInt("googleFlowStageScene", 0);
        if ("GENERATION_STARTED".equals(flowStage) && stagedScene == nextPromptIndex + 1) {
            if (UiCheckHelper.isGenerationStillInProgress(fg.elements)) {
                return StepOutcome.waitingUser(
                    "Google Flow Scene " + stagedScene + " अभी generate हो रही है।",
                    "FLOW_GENERATION_IN_PROGRESS",
                    "JARVIS generation indicator हटने तक इंतजार करेगा; फिर Videos tab खोलेगा।"
                );
            }
            UiElementInfo videosTab = UiCheckHelper.findExactAction(fg.elements, "Videos");
            if (videosTab == null) {
                return StepOutcome.waitingUser(
                    "Scene " + stagedScene + " की generation रुक गई है, लेकिन unique Videos tab नहीं मिला।",
                    "FLOW_VIDEOS_TAB_NOT_FOUND",
                    "Flow में Videos tab दिखने पर Resume करें; नया Generate दोबारा नहीं दबाया जाएगा।"
                );
            }
            ActionOutcome openedVideos = driver.click(
                videosTab.viewId, videosTab.contentDesc, videosTab.text, "google_flow"
            );
            if (!openedVideos.ok) {
                return StepOutcome.waitingUser(
                    "Google Flow Videos tab नहीं खुला।",
                    "FLOW_VIDEOS_TAB_OPEN_FAILED",
                    "Videos tab पर manually जाएँ और Resume करें।"
                );
            }
            projectRepository.updateWorkflowArtifacts(projectId, data -> {
                data.put("googleFlowStage", "VIDEO_LIBRARY_OPEN");
                data.put("googleFlowStageScene", stagedScene);
            });
            return StepOutcome.waitingUser(
                "Scene " + stagedScene + " generate हो चुकी है; Videos library खुल गई है।",
                "FLOW_VIDEO_LIBRARY_OPEN",
                "JARVIS अब इसी Scene की नई clip को uniquely पहचानकर Download करेगा।"
            );
        }
        if ("VIDEO_LIBRARY_OPEN".equals(flowStage) && stagedScene == nextPromptIndex + 1) {
            UiElementInfo videoTile = UiCheckHelper.findUniqueVideoTile(fg.elements);
            if (videoTile == null) {
                // Safe recovery: if the user has already opened the newly generated clip,
                // recognize its detail screen by the unique overflow action. Never guess a tile.
                UiElementInfo detailMenu = UiCheckHelper.findMoreOptionsAction(fg.elements);
                if (detailMenu != null) {
                    persistFlowStage(projectId, "VIDEO_DETAIL_OPEN", stagedScene);
                    return flowWait("FLOW_VIDEO_DETAIL_RECOGNIZED",
                        "Generated clip की detail screen पहचान ली गई; अब Download menu खुलेगा।",
                        "Resume करें।");
                }
                return flowWait("FLOW_VIDEO_ITEM_NOT_UNIQUELY_IDENTIFIED",
                    "Videos library में Scene " + stagedScene + " की एक unique video tile पहचान नहीं हुई।",
                    "गलत पुरानी clip नहीं चुनी गई। Scene " + stagedScene + " की नई clip पर manually tap करें, फिर Resume करें।");
            }
            ActionOutcome opened = driver.click(videoTile.viewId, videoTile.contentDesc, videoTile.text, "google_flow");
            if (!opened.ok) return flowWait("FLOW_VIDEO_OPEN_FAILED", "Generated video नहीं खुली।", "Videos library में सही नई clip खोलकर Resume करें।");
            persistFlowStage(projectId, "VIDEO_DETAIL_OPEN", stagedScene);
            return flowWait("FLOW_VIDEO_DETAIL_OPEN", "Scene " + stagedScene + " की video detail खुली।", "अगले चरण में JARVIS More options खोलेगा।");
        }
        if ("VIDEO_DETAIL_OPEN".equals(flowStage) && stagedScene == nextPromptIndex + 1) {
            UiElementInfo more = UiCheckHelper.findMoreOptionsAction(fg.elements);
            if (more == null) return flowWait("FLOW_MORE_MENU_NOT_FOUND", "Video detail में More options button नहीं मिला।", "तीन-बिंदु menu उपलब्ध होने पर Resume करें।");
            ActionOutcome opened = driver.click(more.viewId, more.contentDesc, more.text, "google_flow");
            if (!opened.ok) return flowWait("FLOW_MORE_MENU_OPEN_FAILED", "Video options menu नहीं खुला।", "More options खोलकर Resume करें।");
            persistFlowStage(projectId, "VIDEO_MENU_OPEN", stagedScene);
            return flowWait("FLOW_VIDEO_MENU_OPEN", "Scene " + stagedScene + " का options menu खुला।", "अगले चरण में Download चुना जाएगा।");
        }
        if ("VIDEO_MENU_OPEN".equals(flowStage) && stagedScene == nextPromptIndex + 1) {
            if (clipImportService == null) return flowWait("FLOW_CLIP_IMPORT_UNAVAILABLE", "Clip import service उपलब्ध नहीं है।", "Android production build में चलाएँ।");
            UiElementInfo download = UiCheckHelper.findExactAction(fg.elements, "Download");
            if (download == null) return flowWait("FLOW_DOWNLOAD_MENU_ITEM_NOT_FOUND", "Options menu में Download नहीं मिला।", "Download विकल्प दिखने पर Resume करें।");
            MediaStoreVideoScanner.Baseline baseline = clipImportService.captureDownloadBaseline();
            boolean baselineSaved = projectRepository.updateWorkflowArtifacts(projectId, data -> {
                JSONObject b = new JSONObject();
                b.put("timestampMs", baseline.timestampMs);
                JSONArray ids = new JSONArray();
                for (Long id : baseline.existingIds) ids.put(id);
                b.put("existingIds", ids);
                data.put("googleFlowDownloadBaseline", b);
            });
            if (!baselineSaved) return flowWait("FLOW_DOWNLOAD_BASELINE_SAVE_FAILED", "Download baseline save नहीं हुआ।", "Project metadata ठीक करके फिर प्रयास करें।");
            ActionOutcome clicked = driver.click(download.viewId, download.contentDesc, download.text, "google_flow");
            if (!clicked.ok) return flowWait("FLOW_DOWNLOAD_MENU_CLICK_FAILED", "Download विकल्प नहीं खुला।", "Flow menu में Download दबाकर Resume करें।");
            persistFlowStage(projectId, "DOWNLOAD_DIALOG_OPEN", stagedScene);
            return flowWait("FLOW_DOWNLOAD_DIALOG_OPEN", "Download resolution dialog खुलना चाहिए।", "Default selected resolution बदले बिना Download दबाने का अगला चरण चलेगा।");
        }
        if ("DOWNLOAD_DIALOG_OPEN".equals(flowStage) && stagedScene == nextPromptIndex + 1) {
            UiElementInfo confirmDownload = UiCheckHelper.findExactAction(fg.elements, "Download");
            if (confirmDownload == null) return flowWait("FLOW_DOWNLOAD_CONFIRM_NOT_FOUND", "Download confirmation button नहीं मिला।", "Resolution dialog में Download button दिखने पर Resume करें।");
            ActionOutcome clicked = driver.click(confirmDownload.viewId, confirmDownload.contentDesc, confirmDownload.text, "google_flow");
            if (!clicked.ok) return flowWait("FLOW_DOWNLOAD_CONFIRM_FAILED", "Clip download शुरू नहीं हुआ।", "Download दबाकर Resume करें।");
            persistFlowStage(projectId, "DOWNLOAD_STARTED", stagedScene);
            return flowWait("FLOW_DOWNLOAD_STARTED", "Scene " + stagedScene + " की clip download शुरू हुई।", "JARVIS नई video को MediaStore से खोजकर project में save करेगा।");
        }
        if ("DOWNLOAD_STARTED".equals(flowStage) && stagedScene == nextPromptIndex + 1) {
            if (clipImportService == null) return flowWait("FLOW_CLIP_IMPORT_UNAVAILABLE", "Clip import service उपलब्ध नहीं है।", "Android production build में चलाएँ।");
            JSONObject baselineJson = artifacts.optJSONObject("googleFlowDownloadBaseline");
            if (baselineJson == null) return flowWait("FLOW_DOWNLOAD_BASELINE_MISSING", "Download baseline नहीं मिला।", "Download दोबारा शुरू करने से पहले baseline capture करें।");
            Set<Long> ids = new HashSet<>();
            JSONArray idArray = baselineJson.optJSONArray("existingIds");
            if (idArray != null) for (int i = 0; i < idArray.length(); i++) ids.add(idArray.optLong(i));
            MediaStoreVideoScanner.Baseline baseline = new MediaStoreVideoScanner.Baseline(baselineJson.optLong("timestampMs"), ids);
            GoogleFlowClipImportService.ImportResult imported = clipImportService.waitAndImport(
                projectId, stagedScene, baseline, 120000L
            );
            if (!imported.imported) return flowWait(imported.code, imported.detail,
                "Download पूरा होने और Gallery/Files में नई clip दिखने पर Resume करें; गलत file import नहीं होगी।");
            projectRepository.updateWorkflowArtifacts(projectId, data -> {
                data.remove("googleFlowStage");
                data.remove("googleFlowStageScene");
                data.remove("googleFlowDownloadBaseline");
                data.put("googleFlowLastImportedScene", stagedScene);
            });
            return flowWait("FLOW_CLIP_IMPORTED_VERIFIED",
                "Scene " + stagedScene + " की clip project में save और SHA-256 verify हो गई।",
                "अगली Scene शुरू करने के लिए Resume करें।");
        }

        // Production automation uses the real picker. The dependency-free constructor
        // is retained for JVM tests, where no Android picker can be foregrounded.
        if (imageHandoff != null) {
            // Flow's observed UI is two-stage: Images opens the media panel inside
            // Flow; Upload in that panel opens Android's system photo picker.
            UiElementInfo mediaAction = null;
            for (UiElementInfo element : fg.elements) {
                if (element == null || !element.enabled || !element.clickable) continue;
                String desc = element.contentDesc == null ? "" : element.contentDesc.trim();
                String label = element.text == null ? "" : element.text.trim();
                if ("images".equalsIgnoreCase(desc)
                    || "add media".equalsIgnoreCase(desc)
                    || "add media".equalsIgnoreCase(label)) {
                    if (mediaAction != null) {
                        mediaAction = null;
                        break;
                    }
                    mediaAction = element;
                }
            }
            if (mediaAction == null) {
                return StepOutcome.waitingUser(
                    "Google Flow में Images/Add media action uniquely नहीं मिला।",
                    "FLOW_IMAGES_BUTTON_NOT_FOUND",
                    "Flow Video composer पर लौटें और Resume करें।"
                );
            }
            ActionOutcome openMedia = driver.click(
                mediaAction.viewId, mediaAction.contentDesc,
                mediaAction.text, "google_flow"
            );
            if (!openMedia.ok) {
                return StepOutcome.waitingUser(
                    "Google Flow का media panel नहीं खुला।",
                    "FLOW_MEDIA_PANEL_OPEN_FAILED",
                    "Flow में Images या Add media दबाकर media panel खोलें; फिर Resume करें।"
                );
            }

            // Do not assume Images itself opens Android's picker. Re-inspect Flow
            // first and look for the actual Upload action shown in the media panel.
            ActionOutcome mediaScreen = driver.waitForForeground("google_flow", foregroundTimeoutMs);
            if (!mediaScreen.ok
                || !JarvisAccessibilityService.PKG_GOOGLE_FLOW.equals(mediaScreen.targetPackage)) {
                return flowWait("FLOW_MEDIA_PANEL_NOT_VERIFIED",
                    "Flow का media panel foreground में verify नहीं हुआ।",
                    "Flow के media panel पर लौटकर Resume करें।");
            }
            // Flow may show either the media-source sheet (Capture / Images / Library)
            // or the Library page (Upload). Prefer Images so Android opens its picker;
            // never browse or import an image manually from the user's gallery.
            UiElementInfo imagesAction = UiCheckHelper.findExactAction(mediaScreen.elements, "Images");
            if (imagesAction != null) {
                ActionOutcome imagesClicked = driver.click(
                    imagesAction.viewId, imagesAction.contentDesc,
                    imagesAction.text, "google_flow"
                );
                if (!imagesClicked.ok) {
                    return flowWait("FLOW_IMAGES_SOURCE_FAILED",
                        "Flow का Images source नहीं खुला।",
                        "Flow media source sheet पर लौटकर Resume करें।");
                }
            } else {
                UiElementInfo uploadAction = UiCheckHelper.findExactAction(mediaScreen.elements, "Upload");
                if (uploadAction != null) {
                    ActionOutcome uploadClicked = driver.click(
                        uploadAction.viewId, uploadAction.contentDesc,
                        uploadAction.text, "google_flow"
                    );
                    if (!uploadClicked.ok) {
                        return flowWait("FLOW_UPLOAD_ACTION_FAILED",
                            "Flow का Upload action दबाया नहीं जा सका।",
                            "Flow Library के Upload विकल्प पर लौटकर Resume करें।");
                    }
                } else {
                    return flowWait("FLOW_MEDIA_SOURCE_NOT_FOUND",
                        "Flow में Images या Upload का unique विकल्प नहीं मिला।",
                        "Flow के media source panel पर लौटकर Resume करें।");
                }
            }

            ActionOutcome picker = driver.waitForForeground("file_picker", foregroundTimeoutMs);
            if (!picker.ok) {
                return StepOutcome.waitingUser(
                    "Flow के Upload के बाद Android image picker foreground में नहीं आया।",
                    "FLOW_IMAGE_PICKER_NOT_VISIBLE",
                    "Flow media panel में Upload दबाएँ; Android photo picker खुलने पर JARVIS में Resume करें।"
                );
            }
            String expectedImageName = artifacts.optString(
                "googleFlowPickerImageName",
                String.format(java.util.Locale.US, "JARVIS_Flow_Scene_%04d", nextPromptIndex + 1)
            );
            UiElementInfo exactImage = UiCheckHelper.findExactSceneImage(
                picker.elements, expectedImageName
            );
            if (exactImage == null) {
                return StepOutcome.waitingUser(
                    "Picker में Scene " + (nextPromptIndex + 1)
                        + " की exact JARVIS image पहचान नहीं हुई या एक से अधिक matching items मिले।",
                    "FLOW_SCENE_IMAGE_NOT_UNIQUELY_IDENTIFIED",
                    "गलत thumbnail नहीं चुना गया। Picker में JARVIS_Flow_Scene image दिखाई देने पर Inspect output भेजें।"
                );
            }
            ActionOutcome selectImage = driver.click(
                exactImage.viewId,
                exactImage.contentDesc,
                exactImage.text,
                "file_picker"
            );
            if (!selectImage.ok) {
                return StepOutcome.waitingUser(
                    "Scene " + (nextPromptIndex + 1) + " की exact image select नहीं हो सकी।",
                    "FLOW_SCENE_IMAGE_SELECT_FAILED",
                    "Picker में उसी JARVIS_Flow_Scene image को चुनकर वापस Flow आएँ।"
                );
            }
            ActionOutcome returnedToFlow = driver.waitForForeground("google_flow", foregroundTimeoutMs);
            if (!returnedToFlow.ok
                || !JarvisAccessibilityService.PKG_GOOGLE_FLOW.equals(returnedToFlow.targetPackage)) {
                return StepOutcome.waitingUser(
                    "Image select हुई, लेकिन Flow screen पर वापसी verify नहीं हुई।",
                    "FLOW_IMAGE_SELECTION_RETURN_UNVERIFIED",
                    "Flow पर वापस आएँ; JARVIS गलत Scene के साथ आगे नहीं बढ़ेगा।"
                );
            }
            fg = driver.inspectScreen("google_flow");
            if (!fg.ok || !JarvisAccessibilityService.PKG_GOOGLE_FLOW.equals(fg.targetPackage)) {
                return StepOutcome.waitingUser(
                    "Image attach होने के बाद Flow की नई स्क्रीन verify नहीं हुई।",
                    "FLOW_POST_PICKER_SCREEN_UNVERIFIED",
                    "Flow Video Generation screen पर लौटें और Resume करें।"
                );
            }
        }

        UiElementInfo inputField = UiCheckHelper.findPromptInputField(fg.elements);
        boolean promptEntered = false;
        if (inputField != null) {
            ActionOutcome typed = driver.setText(
                inputField.viewId,
                inputField.contentDesc,
                UiCheckHelper.resolveInputSelectorText(inputField),
                animationPrompts.get(nextPromptIndex),
                "google_flow"
            );
            promptEntered = typed.ok;
        }

        if (!promptEntered) {
            return StepOutcome.waitingUser(
                "Google Flow में Scene " + (nextPromptIndex + 1) + " का Animation Prompt दर्ज नहीं हो सका।",
                "FLOW_PROMPT_ENTRY_FAILED",
                "Prompt field की पहचान जाँचें; JARVIS Generate दबाए बिना रुकेगा।"
            );
        }
        UiElementInfo generateButton = UiCheckHelper.findExactAction(fg.elements, "Generate");
        if (generateButton == null) {
            return StepOutcome.waitingUser(
                "Scene " + (nextPromptIndex + 1) + " का prompt दर्ज है, लेकिन unique enabled Generate button नहीं मिला।",
                "FLOW_GENERATE_BUTTON_NOT_FOUND",
                "Flow की Video Generation screen पर Generate button उपलब्ध होने पर Resume करें।"
            );
        }
        ActionOutcome generate = driver.click(
            generateButton.viewId, generateButton.contentDesc,
            generateButton.text, "google_flow"
        );
        if (!generate.ok) {
            return StepOutcome.waitingUser(
                "Scene " + (nextPromptIndex + 1) + " के लिए Generate दबाया नहीं जा सका।",
                "FLOW_GENERATE_CLICK_FAILED",
                "Flow screen verify करें और Resume करें।"
            );
        }
        final int generatedScene = nextPromptIndex + 1;
        boolean stageSaved = projectRepository.updateWorkflowArtifacts(projectId, data -> {
            data.put("googleFlowStage", "GENERATION_STARTED");
            data.put("googleFlowStageScene", generatedScene);
            data.put("googleFlowGenerationRequestedAtMs", System.currentTimeMillis());
        });
        if (!stageSaved) {
            return StepOutcome.waitingUser(
                "Generate दबा दिया गया, लेकिन Scene generation state save नहीं हुई।",
                "FLOW_GENERATION_STATE_SAVE_FAILED",
                "Flow में चल रही generation को दोबारा Generate न करें; project state जाँचें।"
            );
        }
        return StepOutcome.waitingUser(
            "Google Flow ने Scene " + generatedScene + "/" + animationPrompts.size()
                + " के लिए Generate action स्वीकार किया।",
            "FLOW_GENERATION_STARTED",
            "JARVIS अब generation status जाँचेगा और पूरा होने पर Videos tab खोलेगा।"
        );
    }


    /**
     * Resolves the image assigned to the next clip scene. Imported image metadata
     * is scene-ordered by ImageArtifactImporter; verify the actual project file and
     * SHA-256 again immediately before handing it to Google Flow.
     */
    private String verifySceneImage(String projectId, JSONArray images, int sceneIndex) {
        if (images == null || sceneIndex < 0 || sceneIndex >= images.length()) {
            return "matching image entry is missing";
        }
        JSONObject entry = images.optJSONObject(sceneIndex);
        if (entry == null) {
            return "image metadata is missing; re-import the image through JARVIS";
        }
        int sceneNumber = entry.optInt("sceneNumber", sceneIndex + 1);
        if (sceneNumber != sceneIndex + 1) {
            return "image is assigned to Scene " + sceneNumber + " instead";
        }
        String path = entry.optString("relativePath", entry.optString("filePath", ""));
        if (path.trim().isEmpty()) {
            return "project image path is missing";
        }
        String sha = entry.optString("sha256", "");
        if (sha.trim().isEmpty()) {
            return "image SHA-256 metadata is missing";
        }
        File imageFile = projectRepository.resolveArtifactFile(projectId, path);
        ArtifactCheckResult check = artifactVerifier.verifyImageFile(imageFile, sha);
        return check.verified ? "" : check.detail;
    }

    private ClipVerificationSummary verifyPersistedClips(
        String projectId,
        JSONObject artifacts,
        List<String> animationPrompts
    ) {
        JSONArray clips = artifacts.optJSONArray("generatedClips");
        if (clips == null || clips.length() == 0) {
            return new ClipVerificationSummary(0, false, "");
        }
        if (clips.length() > animationPrompts.size()) {
            return new ClipVerificationSummary(
                0, false, "Imported clip count exceeds the Animation Prompt scene count."
            );
        }

        int verifiedCount = 0;
        for (int i = 0; i < clips.length(); i++) {
            JSONObject entry = clips.optJSONObject(i);
            if (entry == null) {
                return new ClipVerificationSummary(verifiedCount, false, "Invalid clip metadata.");
            }
            int storedSceneNumber = entry.optInt("sceneNumber", i + 1);
            if (storedSceneNumber != i + 1) {
                return new ClipVerificationSummary(
                    verifiedCount,
                    false,
                    "Clip #" + (i + 1) + " is marked as Scene " + storedSceneNumber
                        + "; clips must be imported in scene order."
                );
            }
            String path = entry.optString("relativePath", entry.optString("filePath", ""));
            String expectedSha = entry.optString("sha256", "");
            File resolved = projectRepository.resolveArtifactFile(projectId, path);
            ArtifactCheckResult check = artifactVerifier.verifyVideoClipFile(resolved, expectedSha);
            if (!check.verified) {
                return new ClipVerificationSummary(
                    verifiedCount,
                    false,
                    "Clip #" + (i + 1) + ": " + check.detail
                );
            }

            verifiedCount++;
        }
        return new ClipVerificationSummary(verifiedCount, verifiedCount == clips.length(), "");
    }

    private boolean persistFlowStage(String projectId, String stage, int sceneNumber) {
        return projectRepository.updateWorkflowArtifacts(projectId, data -> {
            data.put("googleFlowStage", stage);
            data.put("googleFlowStageScene", sceneNumber);
            data.put("googleFlowStageUpdatedAtMs", System.currentTimeMillis());
        });
    }

    private static StepOutcome flowWait(String code, String message, String nextAction) {
        return StepOutcome.waitingUser(message, code, nextAction);
    }

    private static List<String> readSavedAnimationPrompts(JSONObject artifacts) {
        List<String> list = new ArrayList<>();
        JSONArray arr = artifacts.optJSONArray("chatgptAnimationPrompts");
        if (arr != null) {
            for (int i = 0; i < arr.length(); i++) {
                String item = arr.optString(i, "").trim();
                if (!item.isEmpty()) {
                    list.add(item);
                }
            }
        }
        return list;
    }

    private static final class ClipVerificationSummary {
        final int verifiedCount;
        final boolean allValid;
        final String failureDetail;

        ClipVerificationSummary(int verifiedCount, boolean allValid, String failureDetail) {
            this.verifiedCount = verifiedCount;
            this.allValid = allValid;
            this.failureDetail = failureDetail;
        }
    }
}
