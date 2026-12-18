package com.jarvis.ai;

import com.jarvis.ai.ArtifactVerifier.ArtifactCheckResult;
import com.jarvis.ai.AutomationDriver.ActionOutcome;
import com.jarvis.ai.AutomationDriver.UiElementInfo;
import com.jarvis.ai.ImageArtifactImporter.ImageImportCandidate;
import com.jarvis.ai.ImageArtifactImporter.ImportBatchResult;
import com.jarvis.ai.MediaPermissionHelper.MediaPermissionController;
import com.jarvis.ai.MediaPermissionHelper.PermissionStatus;
import com.jarvis.ai.MediaStoreImageScanner.DiscoveredImage;
import com.jarvis.ai.MediaStoreImageScanner.MediaBaseline;
import com.jarvis.ai.MediaStoreImageScanner.MediaScanner;
import com.jarvis.ai.TaskModels.StepOutcome;
import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Phase 2 Step 6 Meta AI automation handler:
 * - Verifies already-saved generatedImages via ArtifactVerifier + SHA-256.
 * - Enforces Android 12/13/14+ media permissions before MediaStore auto-save (returning WAITING_USER if denied).
 * - Launches Meta AI, submits image prompt, waits for generation completion, finds & clicks Download/Save.
 * - Snapshots pre-download MediaStore timestamp + IDs BEFORE clicking Download, queries ONLY new images
 *   saved after that timestamp, copies them into ProjectRepository's artifacts/images, verifies real
 *   image decode + size + SHA-256, deduplicates generatedImages in workflow_artifacts.json, and marks
 *   COMPLETED strictly when verified new images are persisted.
 */
public class MetaAiStepAutomation {

    public static final String META_AI_URL = "https://www.meta.ai";
    private static final long FOREGROUND_TIMEOUT_MS = 8000L;
    private static final long GENERATION_WAIT_MS = 90000L;
    private static final long MEDIASTORE_WAIT_MS = 45000L;
    private static final long POLL_INTERVAL_MS = 800L;

    private final ProjectRepository projectRepository;
    private final AutomationDriver driver;
    private final ArtifactVerifier artifactVerifier;
    private final MediaPermissionController permissionController;
    private final MediaScanner mediaScanner;
    private final ImageArtifactImporter imageImporter;
    private final long foregroundTimeoutMs;
    private final long generationWaitMs;
    private final long mediaStoreWaitMs;
    private final long pollIntervalMs;

    public MetaAiStepAutomation(
        ProjectRepository projectRepository,
        AutomationDriver driver,
        ArtifactVerifier artifactVerifier
    ) {
        this(
            projectRepository,
            driver,
            artifactVerifier,
            FOREGROUND_TIMEOUT_MS,
            GENERATION_WAIT_MS,
            POLL_INTERVAL_MS
        );
    }

    public MetaAiStepAutomation(
        ProjectRepository projectRepository,
        AutomationDriver driver,
        ArtifactVerifier artifactVerifier,
        long foregroundTimeoutMs,
        long generationWaitMs,
        long pollIntervalMs
    ) {
        this(
            projectRepository,
            driver,
            artifactVerifier,
            defaultGrantedController(),
            defaultEmptyMediaScanner(),
            new ImageArtifactImporter(null, projectRepository, artifactVerifier),
            foregroundTimeoutMs,
            generationWaitMs,
            MEDIASTORE_WAIT_MS,
            pollIntervalMs
        );
    }

    public MetaAiStepAutomation(
        ProjectRepository projectRepository,
        AutomationDriver driver,
        ArtifactVerifier artifactVerifier,
        MediaPermissionController permissionController,
        MediaScanner mediaScanner,
        ImageArtifactImporter imageImporter
    ) {
        this(
            projectRepository,
            driver,
            artifactVerifier,
            permissionController,
            mediaScanner,
            imageImporter,
            FOREGROUND_TIMEOUT_MS,
            GENERATION_WAIT_MS,
            MEDIASTORE_WAIT_MS,
            POLL_INTERVAL_MS
        );
    }

    public MetaAiStepAutomation(
        ProjectRepository projectRepository,
        AutomationDriver driver,
        ArtifactVerifier artifactVerifier,
        MediaPermissionController permissionController,
        MediaScanner mediaScanner,
        ImageArtifactImporter imageImporter,
        long foregroundTimeoutMs,
        long generationWaitMs,
        long mediaStoreWaitMs,
        long pollIntervalMs
    ) {
        this.projectRepository = projectRepository;
        this.driver = driver;
        this.artifactVerifier = artifactVerifier;
        this.permissionController = permissionController != null
            ? permissionController
            : defaultGrantedController();
        this.mediaScanner = mediaScanner != null
            ? mediaScanner
            : defaultEmptyMediaScanner();
        this.imageImporter = imageImporter != null
            ? imageImporter
            : new ImageArtifactImporter(null, projectRepository, artifactVerifier);
        this.foregroundTimeoutMs = foregroundTimeoutMs;
        this.generationWaitMs = generationWaitMs;
        this.mediaStoreWaitMs = mediaStoreWaitMs;
        this.pollIntervalMs = pollIntervalMs;
    }

    public StepOutcome execute(String projectId) {
        JSONObject artifacts = projectRepository.loadWorkflowArtifacts(projectId);
        String invalidPrompt = findInvalidImagePrompt(artifacts);
        if (!invalidPrompt.isEmpty()) {
            return StepOutcome.waitingUser(
                "Meta AI: Scene " + invalidPrompt + " में असली image prompt की जगह status text सेव है; JARVIS उसे Meta AI में नहीं डालेगा।",
                "META_AI_IMAGE_PROMPT_INVALID",
                "ChatGPT Image Prompt Generation दोबारा चलाएँ और सुनिश्चित करें कि Scene का पूरा image prompt सेव हुआ है।"
            );
        }
        List<String> prompts = readSavedImagePrompts(artifacts);
        if (prompts.isEmpty()) {
            return StepOutcome.waitingUser(
                "Meta AI Image Generation: ChatGPT से प्राप्त verified Image Prompts अभी सेव नहीं हैं।",
                "MISSING_IMAGE_PROMPTS",
                "पहले Step 4 (ChatGPT Image Prompts) पूरा करें।"
            );
        }

        ImageVerificationSummary existingSummary = verifyPersistedImages(projectId, artifacts);
        if (existingSummary.failureDetail != null && !existingSummary.failureDetail.isEmpty()) {
            return StepOutcome.waitingUser(
                "Meta AI Image Verification विफल: " + existingSummary.failureDetail,
                "IMAGE_ARTIFACT_VERIFICATION_FAILED",
                "Meta AI images दोबारा डाउनलोड करके JARVIS में Import Images से चुनें।"
            );
        }
        // Keep a durable prompt cursor that reflects both stored cursor progress
        // and already-verified image files so Resume never drops completed scenes.
        int storedCursor = artifacts != null
            ? artifacts.optInt("metaAiNextPromptIndex", existingSummary.verifiedCount)
            : existingSummary.verifiedCount;
        int nextPromptIndex = Math.max(storedCursor, existingSummary.verifiedCount);
        nextPromptIndex = Math.max(0, Math.min(nextPromptIndex, prompts.size()));
        if (nextPromptIndex >= prompts.size()) {
            if (existingSummary.verifiedCount >= prompts.size() && existingSummary.allValid) {
                return StepOutcome.completed(
                    "All " + prompts.size() + " Meta AI images are saved and SHA-256 verified."
                );
            }
            return StepOutcome.waitingUser(
                "सभी prompts process हुए, लेकिन verified image count कम है (" 
                    + existingSummary.verifiedCount + "/" + prompts.size() + ")।",
                "META_AI_IMAGE_COUNT_MISMATCH",
                "Missing image को Meta AI से डाउनलोड करके JARVIS में Import Images करें।"
            );
        }
        PermissionStatus permStatus = permissionController.checkStatus();
        if (permStatus == PermissionStatus.DENIED) {
            boolean dialogRequested = permissionController.requestPermission();
            return StepOutcome.waitingUser(
                "Meta AI image auto-save के लिए Media/Photos अनुमति आवश्यक है"
                    + (dialogRequested ? " (अनुमति संवाद खोला गया है)।" : "।"),
                "MEDIA_PERMISSION_REQUIRED",
                "कृपया Photos/Images अनुमति दें — अनुमति मिलते ही प्रक्रिया अपने आप जारी रहेगी, या '🖼 Import Images' से चुनें।"
            );
        }

        // Resume an acknowledged download before opening Meta AI or sending anything.
        // Reuse the original pre-click snapshot, not a new baseline that hides the file.
        MediaBaseline savedDownload = readPendingDownload(artifacts, nextPromptIndex);
        if (savedDownload != null) {
            return finishDownloadedImage(projectId, prompts, nextPromptIndex, savedDownload);
        }

        if (!driver.isAccessibilityRegistered()) {
            return StepOutcome.waitingUser(
                "Meta AI Image Generation: Accessibility Service इस build में उपलब्ध नहीं है।",
                "ACCESSIBILITY_UNAVAILABLE",
                "Meta AI (" + META_AI_URL + ") खोलकर saved prompts से images डाउनलोड करें, फिर JARVIS में Import Images चुनें।"
            );
        }

        if (!driver.isAccessibilityConnected()) {
            return StepOutcome.waitingUser(
                "Meta AI Image Generation: Accessibility Service चालू/connected नहीं है।",
                "ACCESSIBILITY_DISCONNECTED",
                "Accessibility चालू करें या Meta AI में images बनाकर JARVIS में Import Images से सेव करें।"
            );
        }

        // Native package discovery and verification belong to launchApp. A missing
        // saved package is normal on the first run and must not trigger the disabled web path.
        boolean launched = driver.launchApp("meta_ai");
        if (!launched) {
            return StepOutcome.waitingUser(
                "Meta AI का इंस्टॉल किया गया ऐप खोला नहीं जा सका।",
                "META_AI_LAUNCH_FAILED",
                "Meta AI ऐप इंस्टॉल/सक्षम है या नहीं जाँचें। जरूरत हो तो Verify Apps में सही package ID कन्फर्म करें, फिर Resume दबाएँ।"
            );
        }

        ActionOutcome fg = driver.waitForForeground("meta_ai", foregroundTimeoutMs);
        if (!fg.ok) {
            return StepOutcome.waitingUser(
                "Meta AI समय पर foreground में नहीं आया (" + fg.detail + ")।",
                "META_AI_FOREGROUND_TIMEOUT",
                "Meta AI स्क्रीन खोलें, Login जांचें और images बनाकर Import Images दबाएँ।"
            );
        }

        if (UiCheckHelper.isWrongForegroundForMetaAi(fg.targetPackage)) {
            return StepOutcome.waitingUser(
                "गलत ऐप (" + fg.targetPackage + ") foreground में खुला है; Step 6 के लिए वास्तविक Meta AI खोलना आवश्यक है।",
                "WRONG_FOREGROUND_APP_ACTIVE",
                "ChatGPT/अन्य ऐप की जगह Meta AI (" + META_AI_URL + ") खोलें, फिर Resume दबाएँ।"
            );
        }
        if (UiCheckHelper.isChromeUrlOrWrongPageForMetaAi(fg.targetPackage, fg.elements)
            || !UiCheckHelper.isVerifiedMetaAiScreen(fg.targetPackage, fg.elements)) {
            return StepOutcome.waitingUser(
                "Chrome में वास्तविक Meta AI पेज सत्यापित नहीं हुआ (" + fg.targetPackage + ")।",
                "META_AI_PAGE_NOT_VERIFIED",
                "Chrome में " + META_AI_URL + " खोलें (chatgpt.com या खाली टैब नहीं), फिर Resume दबाएँ।"
            );
        }

        if (UiCheckHelper.containsLoginOrCaptcha(fg.elements)) {
            return StepOutcome.waitingUser(
                "Meta AI पर Login / CAPTCHA सत्यापन दिखाई दिया।",
                "LOGIN_OR_CAPTCHA_REQUIRED",
                "Meta AI में Login/CAPTCHA पूरा करें, images जनरेट कर Download या Import Images दबाएँ।"
            );
        }

        String screenError = UiCheckHelper.detectBlockingErrorText(fg.elements);
        if (!screenError.isEmpty()) {
            return StepOutcome.waitingUser(
                "Meta AI स्क्रीन पर त्रुटि दिखी: " + screenError,
                "META_AI_ERROR_DETECTED",
                "त्रुटि हल करें, images डाउनलोड कर JARVIS में Import Images दबाएँ।"
            );
        }

        String currentPrompt = prompts.get(nextPromptIndex).trim();
        boolean pending = artifacts.optInt("metaAiPendingPromptIndex", -1) == nextPromptIndex
            && currentPrompt.equals(artifacts.optString("metaAiPendingPromptText", ""));
        boolean viewer = MetaAiViewerControls.isViewer(fg.elements)
            || MetaAiViewerControls.hasImageEditComposer(fg.elements);
        UiElementInfo inputField = viewer ? null : UiCheckHelper.findPromptInputField(fg.elements);
        UiElementInfo immediateDownloadBtn = findDownloadButton(fg.elements);
        boolean submittedPrompt = pending;

        // After a verified download, Meta AI commonly remains in its image
        // viewer. Use the Accessibility global Back action only while the
        // approved Meta AI window is foreground, then positively detect the
        // prompt composer before typing anything.
        if (!pending && (nextPromptIndex > 0 || viewer) && inputField == null) {
            ActionOutcome back = driver.goBack("meta_ai");
            if (!back.ok) {
                return StepOutcome.waitingUser(
                    "पिछली image verify है, लेकिन Meta AI viewer से सुरक्षित Back नहीं हो सका ("
                        + back.detail + ")।",
                    "META_AI_RETURN_TO_PROMPT_COMPOSER",
                    "Meta AI में Back दबाकर prompt composer खोलें, फिर JARVIS में Confirm Step दबाएँ।"
                );
            }

            long composerDeadline = System.currentTimeMillis() + 8000L;
            while (System.currentTimeMillis() < composerDeadline) {
                ActionOutcome afterBack = driver.inspectScreen("meta_ai");
                if (afterBack.ok) {
                    if (UiCheckHelper.isWrongForegroundForMetaAi(afterBack.targetPackage)
                        || UiCheckHelper.isChromeUrlOrWrongPageForMetaAi(afterBack.targetPackage, afterBack.elements)) {
                        return StepOutcome.waitingUser(
                            "Meta AI की जगह अन्य स्क्रीन (" + afterBack.targetPackage + ") सामने आ गई।",
                            "WRONG_FOREGROUND_APP_ACTIVE",
                            "Meta AI स्क्रीन वापस खोलें और Resume दबाएँ।"
                        );
                    }
                    if (UiCheckHelper.containsLoginOrCaptcha(afterBack.elements)) {
                        return StepOutcome.waitingUser(
                            "Back के बाद Meta AI ने Login/CAPTCHA दिखाया।",
                            "LOGIN_OR_CAPTCHA_REQUIRED",
                            "Meta AI में Login पूरा करें, फिर JARVIS में Confirm Step दबाएँ।"
                        );
                    }
                    String afterBackError = UiCheckHelper.detectBlockingErrorText(afterBack.elements);
                    if (!afterBackError.isEmpty()) {
                        return StepOutcome.waitingUser(
                            "Back के बाद Meta AI पर त्रुटि दिखी: " + afterBackError,
                            "META_AI_ERROR_DETECTED",
                            "Meta AI की त्रुटि हल करें और फिर Confirm Step दबाएँ।"
                        );
                    }
                    if (!MetaAiViewerControls.isViewer(afterBack.elements)
                        && !MetaAiViewerControls.hasImageEditComposer(afterBack.elements)) {
                        inputField = UiCheckHelper.findPromptInputField(afterBack.elements);
                        if (inputField != null) {
                            fg = afterBack;
                            immediateDownloadBtn = findDownloadButton(fg.elements);
                            break;
                        }
                    }
                }
                try {
                    Thread.sleep(Math.max(250L, Math.min(500L, pollIntervalMs)));
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return StepOutcome.waitingUser(
                        "Meta AI composer की प्रतीक्षा रोक दी गई।",
                        "META_AI_COMPOSER_WAIT_INTERRUPTED",
                        "Meta AI में prompt composer खोलें और Confirm Step दबाएँ।"
                    );
                }
            }

            if (inputField == null) {
                return StepOutcome.waitingUser(
                    "Back action हुआ, लेकिन Meta AI prompt composer 8 सेकंड में verify नहीं हुआ।",
                    "META_AI_RETURN_TO_PROMPT_COMPOSER",
                    "Meta AI में prompt लिखने वाली screen खोलें; उसके बाद JARVIS में Confirm Step दबाएँ।"
                );
            }
        }

        if (Thread.currentThread().isInterrupted()) {
            return StepOutcome.waitingUser(
                "Meta AI automation interrupted before prompt entry.",
                "TASK_INTERRUPTED",
                "Task status जाँचें; Resume करने पर वर्तमान Scene फिर से verify होगा।"
            );
        }
        // Recover the already-generated card only when its visible prompt preview
        // uniquely matches the current scene and is above that card.
        if (!submittedPrompt && matchesCurrentCard(fg.elements, prompts, nextPromptIndex)) {
            submittedPrompt = savePendingPrompt(projectId, nextPromptIndex, currentPrompt);
            if (!submittedPrompt) return StepOutcome.waitingUser(
                "Meta AI prompt progress सुरक्षित नहीं हो पाया।", "META_AI_PROGRESS_SAVE_FAILED",
                "Resume दबाकर वर्तमान Scene की पुष्टि करें।");
        }
        if (!submittedPrompt && inputField != null) {
            String firstPrompt = currentPrompt;
            if (isStatusPlaceholder(firstPrompt) || firstPrompt.equals(MetaAiImageTestRunner.DEFAULT_TEST_PROMPT)) {
                return StepOutcome.waitingUser(
                    "Meta AI: Scene " + (nextPromptIndex + 1) + " का prompt अमान्य/generic है; इसे Meta AI में सबमिट नहीं किया जाएगा।",
                    "META_AI_IMAGE_PROMPT_INVALID",
                    "ChatGPT से प्राप्त वास्तविक Scene Image Prompt सेव करें, फिर Resume दबाएँ।"
                );
            }
            ActionOutcome typed = driver.setText(
                inputField.viewId,
                inputField.contentDesc,
                UiCheckHelper.resolveInputSelectorText(inputField),
                firstPrompt,
                "meta_ai"
            );
            ActionOutcome recoveredSend = !typed.ok && driver.supportsAdaptiveUiActions()
                ? driver.findMetaAiVisualSend(firstPrompt) : null;
            if (!typed.ok && (recoveredSend == null || !recoveredSend.ok || recoveredSend.elements.size() != 1)) {
                return StepOutcome.waitingUser(
                    "Meta AI में पूरा image prompt दर्ज होने की पुष्टि नहीं हुई (" + typed.detail + ")।",
                    "META_AI_PROMPT_INPUT_FAILED",
                    "Meta AI composer खुला रखें; JARVIS prompt entry दोबारा verify करेगा।"
                );
            }

            // Meta AI may show its own 'Generating/Creating a response' placeholder
            // in the composer. That text is NOT proof that our prompt was submitted.
            // Wait for the actual Send/Generate control to become accessible.
            UiElementInfo submitBtn = recoveredSend != null && recoveredSend.ok && recoveredSend.elements.size() == 1
                ? recoveredSend.elements.get(0) : null;
            long sendDeadline = System.currentTimeMillis() + 12000L;
            while (submitBtn == null && System.currentTimeMillis() < sendDeadline
                && !Thread.currentThread().isInterrupted()) {
                ActionOutcome postType = driver.inspectScreen("meta_ai");
                if (postType.ok) {
                    if (UiCheckHelper.isWrongForegroundForMetaAi(postType.targetPackage)
                        || UiCheckHelper.isChromeUrlOrWrongPageForMetaAi(postType.targetPackage, postType.elements)) {
                        return StepOutcome.waitingUser(
                            "Send से पहले Meta AI foreground से हट गया (" + postType.targetPackage + ")।",
                            "WRONG_FOREGROUND_APP_ACTIVE",
                            "Meta AI खोलकर Resume दबाएँ; गलत ऐप पर Send क्लिक नहीं किया गया।"
                        );
                    }
                    UiElementInfo liveComposer = UiCheckHelper.findPromptInputField(postType.elements);
                    if (driver.supportsAdaptiveUiActions()) {
                        // Prefer the semantic Send label; never guess at an unlabeled mic or mode button.
                        UiElementInfo labelled = UiCheckHelper.findEnabledSendButton(postType.elements);
                        if (labelled != null) {
                            String id = MetaAiViewerControls.label(labelled);
                            if (id.contains("send") || id.contains("submit")) submitBtn = labelled;
                        }
                        if (submitBtn == null) {
                            ActionOutcome visual = driver.findMetaAiVisualSend(currentPrompt);
                            if (visual.ok && visual.elements.size() == 1
                                && MetaAiViewerControls.hasBounds(visual.elements.get(0))) {
                                submitBtn = visual.elements.get(0);
                            }
                        }
                    } else {
                        submitBtn = UiCheckHelper.findEnabledSendButtonForComposer(
                            postType.elements, liveComposer != null ? liveComposer : inputField);
                    }
                    if (submitBtn != null) {
                        break;
                    }
                }
                try {
                    Thread.sleep(350L);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return StepOutcome.waitingUser(
                        "Meta AI Send button की प्रतीक्षा रोक दी गई।",
                        "TASK_INTERRUPTED",
                        "Resume करने पर JARVIS पहले Send button को दोबारा verify करेगा।"
                    );
                }
            }

            if (submitBtn == null) {
                return StepOutcome.waitingUser(
                    "Meta AI में prompt भर गया, लेकिन composer का Send/Generate बटन नहीं मिला।",
                    "META_AI_SEND_BUTTON_NOT_FOUND",
                    "Meta AI स्क्रीन खुली रखें; JARVIS गलत जगह क्लिक नहीं करेगा और image download चरण पर आगे नहीं बढ़ेगा।"
                );
            }

            if (Thread.currentThread().isInterrupted()) {
                return StepOutcome.waitingUser(
                    "Meta AI prompt Send करने से पहले automation रोक दी गई।",
                    "TASK_INTERRUPTED",
                    "Resume करने पर JARVIS Send button को फिर से खोजेगा।"
                );
            }

            ActionOutcome clicked;
            if (!submitBtn.viewId.isEmpty() || !submitBtn.contentDesc.isEmpty()
                || !submitBtn.text.isEmpty()) {
                clicked = driver.click(
                    submitBtn.viewId,
                    submitBtn.contentDesc,
                    submitBtn.text,
                    "meta_ai"
                );
            } else {
                clicked = driver.tapAt(
                    (submitBtn.left + submitBtn.right) / 2.0f,
                    (submitBtn.top + submitBtn.bottom) / 2.0f,
                    "meta_ai"
                );
            }
            if (!clicked.ok && driver.supportsAdaptiveUiActions()
                && !"MetaAiVisualSend".equals(submitBtn.className)) {
                // Re-detect only if the full expected draft is still present: no duplicate send.
                ActionOutcome visual = driver.findMetaAiVisualSend(currentPrompt);
                if (visual.ok && visual.elements.size() == 1) {
                    UiElementInfo hit = visual.elements.get(0);
                    if (MetaAiViewerControls.hasBounds(hit)) {
                        clicked = driver.tapAt((hit.left + hit.right) / 2f,
                            (hit.top + hit.bottom) / 2f, "meta_ai");
                    }
                }
            }
            if (!clicked.ok) {
                return StepOutcome.waitingUser(
                    "Meta AI का Send/Generate control मिला, लेकिन click सफल नहीं हुआ (" + clicked.detail + ")।",
                    "META_AI_SEND_CLICK_FAILED",
                    "Meta AI स्क्रीन खुली रखें; JARVIS केवल पहचाने गए Send control पर दोबारा प्रयास करेगा।"
                );
            }
            if (!savePendingPrompt(projectId, nextPromptIndex, currentPrompt)) {
                return StepOutcome.waitingUser(
                    "Meta AI prompt भेजा गया, लेकिन उसका progress सुरक्षित नहीं हो पाया।",
                    "META_AI_PROGRESS_SAVE_FAILED", "Resume दबाकर वर्तमान Scene की पुष्टि करें।");
            }
            submittedPrompt = true;
        } else if (!submittedPrompt && immediateDownloadBtn == null) {
            return StepOutcome.waitingUser(
                "Meta AI स्क्रीन (" + fg.targetPackage + ") पर prompt input या Download/Save बटन उपलब्ध नहीं मिला।",
                "DOWNLOAD_UI_NOT_FOUND",
                "Meta AI में image जनरेट करके Download/Save बटन दबाएँ या '🖼 Import Images' से फ़ाइल चुनें।"
            );
        }

        // Never treat a stale Download button as success when the current prompt
        // could not be submitted. A new prompt must be positively clicked first.
        DownloadDiscoveryResult dlDiscovery = submittedPrompt
            ? waitForGenerationAndFindDownloadButton(currentPrompt)
            : DownloadDiscoveryResult.found(immediateDownloadBtn);

        if (dlDiscovery.blockingReason != null) {
            return StepOutcome.waitingUser(
                dlDiscovery.blockingDetail,
                dlDiscovery.blockingReason,
                "Meta AI स्क्रीन जांचें, images डाउनलोड करें और Confirm Step या '🖼 Import Images' दबाएँ।"
            );
        }

        if (dlDiscovery.downloadButton == null) {
            String detail = submittedPrompt
                ? "Meta AI में prompt सबमिट किया गया, लेकिन Download/Save बटन UI में नहीं मिला।"
                : "Meta AI स्क्रीन पर Download/Save बटन उपलब्ध नहीं है।";
            return StepOutcome.waitingUser(
                detail,
                "DOWNLOAD_UI_NOT_FOUND",
                "Meta AI में image पूरी होने पर Download/Save दबाएँ या JARVIS में '🖼 Import Images' से चुनें।"
            );
        }

        // Capture timestamp & existing MediaStore IDs strictly BEFORE clicking Download
        MediaBaseline baseline = mediaScanner.captureBaseline();
        if (Thread.currentThread().isInterrupted()) {
            return StepOutcome.waitingUser(
                "Meta AI automation interrupted before Download/Save.",
                "TASK_INTERRUPTED",
                "Task status जाँचें; कोई अगला download action नहीं भेजा गया।"
            );
        }
        UiElementInfo download = dlDiscovery.downloadButton;
        ActionOutcome dlClick = "MetaAiVisualDownload".equals(download.className)
            ? driver.tapAt((download.left + download.right) / 2f,
                (download.top + download.bottom) / 2f, "meta_ai")
            : driver.click(download.viewId, download.contentDesc, download.text, "meta_ai");
        if (!dlClick.ok) {
            return StepOutcome.waitingUser(
                "Meta AI Download/Save बटन पर क्लिक नहीं हो सका (" + dlClick.detail + ")।",
                "DOWNLOAD_CLICK_FAILED",
                "Meta AI में Download/Save बटन खुद दबाएँ और Confirm Step करें या '🖼 Import Images' चुनें।"
            );
        }

        final int downloadIndex = nextPromptIndex;
        if (!projectRepository.updateWorkflowArtifacts(projectId, current -> {
            JSONObject checkpoint = new JSONObject();
            checkpoint.put("sceneIndex", downloadIndex);
            checkpoint.put("timestampMs", baseline.timestampMs);
            checkpoint.put("snapshotComplete", baseline.snapshotComplete);
            JSONArray ids = new JSONArray();
            for (Long id : baseline.existingMediaIds) ids.put(id);
            checkpoint.put("existingIds", ids);
            current.put("metaAiPendingDownload", checkpoint);
        })) {
            return StepOutcome.waitingUser(
                "Download क्लिक हुआ लेकिन उसका checkpoint सुरक्षित नहीं हुआ।",
                "META_AI_PROGRESS_SAVE_FAILED", "डाउनलोड हुई image को Import Images से चुनें।");
        }
        return finishDownloadedImage(projectId, prompts, nextPromptIndex, baseline);
    }

    private static MediaBaseline readPendingDownload(JSONObject artifacts, int index) {
        JSONObject saved = artifacts.optJSONObject("metaAiPendingDownload");
        if (saved == null || saved.optInt("sceneIndex", -1) != index) return null;
        long timestamp = saved.optLong("timestampMs", 0L);
        JSONArray entries = saved.optJSONArray("existingIds");
        if (timestamp <= 0L || entries == null) return null;
        java.util.Set<Long> ids = new java.util.HashSet<>();
        for (int i = 0; i < entries.length(); i++) {
            long id = entries.optLong(i, -1L);
            if (id > 0L) ids.add(id);
        }
        return new MediaBaseline(timestamp, ids, saved.optBoolean("snapshotComplete", false));
    }

    private StepOutcome finishDownloadedImage(String projectId, List<String> prompts,
        int nextPromptIndex, MediaBaseline baseline) {
        List<DiscoveredImage> rawDiscovered = mediaScanner.findNewImagesSince(baseline, mediaStoreWaitMs);
        List<DiscoveredImage> newImages = MediaStoreImageScanner.filterNewMediaEntries(rawDiscovered, baseline);
        if (Thread.currentThread().isInterrupted()) {
            return StepOutcome.waitingUser("Image save की प्रतीक्षा रुकी। Download checkpoint सुरक्षित है।",
                "TASK_INTERRUPTED", "Resume करने पर उसी डाउनलोड की फाइल दोबारा खोजी जाएगी।");
        }
        if (newImages.size() > 1) {
            return StepOutcome.waitingUser(
                "एक Scene के डाउनलोड के बाद एक से अधिक नई images मिलीं। गलत Scene assignment से बचने के लिए import रोका गया।",
                "META_AI_AMBIGUOUS_DOWNLOAD", "Import Images से इसी Scene की सही image चुनें।");
        }
        if (newImages.isEmpty()) {
            PermissionStatus latestPerm = permissionController.checkStatus();
            if (latestPerm == PermissionStatus.PARTIAL_USER_SELECTED) {
                return StepOutcome.waitingUser(
                    "Android 14+ में केवल सीमित 'Selected Photos' अनुमति होने से नई डाउनलोड image MediaStore में नहीं दिखी।",
                    "MEDIA_PERMISSION_PARTIAL_OR_NOT_FOUND",
                    "App Settings में Photos अनुमति 'Allow all' करें या '🖼 Import Images' से डाउनलोड हुई image चुनें।"
                );
            }
            return StepOutcome.waitingUser(
                "Download क्लिक (timestamp=" + baseline.timestampSeconds + "s) के बाद MediaStore में कोई नई image नहीं मिली। पुरानी या गलत images import नहीं की गईं। Download checkpoint सुरक्षित है।",
                "MEDIASTORE_NEW_IMAGE_NOT_FOUND",
                "Resume उसी डाउनलोड की फाइल फिर खोजेगा; Gallery या Downloads में मौजूद सही image को '🖼 Import Images' से भी चुन सकते हैं।"
            );
        }

        List<ImageImportCandidate> candidates = new ArrayList<>();
        for (int i = 0; i < newImages.size(); i++) {
            DiscoveredImage img = newImages.get(i);
            String name = !img.displayName.trim().isEmpty()
                ? img.displayName.trim()
                : ("meta_ai_" + baseline.timestampSeconds + "_" + (i + 1) + ".png");
            candidates.add(new ImageImportCandidate(
                img.uri,
                name,
                ImageArtifactImporter.SOURCE_MEDIASTORE_AUTOSAVE,
                img.mediaStoreId,
                img.dateAddedSec,
                img.streamSupplier
            ));
        }

        ImportBatchResult importResult = imageImporter.importAndVerifyImages(projectId, candidates);
        JSONObject freshArtifacts = projectRepository.loadWorkflowArtifacts(projectId);
        ImageVerificationSummary verifiedSummary = verifyPersistedImages(projectId, freshArtifacts);

        if (importResult.updated && importResult.importedCount > 0
            && verifiedSummary.verifiedCount > 0 && verifiedSummary.allValid) {
            final int verifiedPromptIndex = nextPromptIndex;
            final int completedPromptCount = verifiedPromptIndex + 1;
            boolean cursorSaved = projectRepository.updateWorkflowArtifacts(projectId, current -> {
                current.put("metaAiNextPromptIndex", completedPromptCount);
                current.put("metaAiPromptCount", prompts.size());
                current.put("metaAiLastVerifiedPromptIndex", verifiedPromptIndex);
                current.remove("metaAiPendingPromptIndex");
                current.remove("metaAiPendingPromptText");
                current.remove("metaAiPendingDownload");
            });
            if (!cursorSaved) {
                return StepOutcome.waitingUser(
                    "Image verify हुई, लेकिन अगले prompt का progress सुरक्षित नहीं हो पाया।",
                    "META_AI_PROGRESS_SAVE_FAILED",
                    "JARVIS में workflow फिर से खोलकर Confirm Step दबाएँ; duplicate image import SHA-256 से रोकी जाएगी।"
                );
            }
            if (completedPromptCount >= prompts.size()
                && verifiedSummary.verifiedCount >= prompts.size()) {
                return StepOutcome.completed(
                    "All " + prompts.size() + " Meta AI prompts completed; "
                        + verifiedSummary.verifiedCount + " images saved and SHA-256 verified."
                );
            }
            return StepOutcome.continueStep(
                "Image " + completedPromptCount + "/" + prompts.size()
                    + " JARVIS में सेव और SHA-256 verified हुई। अगली image अपने-आप generate होगी।"
            );
        }

        if (verifiedSummary.verifiedCount > 0 && verifiedSummary.allValid
            && importResult.skippedDuplicateCount > 0) {
            // Recover safely if the image import succeeded but the app stopped
            // before its prompt cursor was persisted.
            final int recoveredPromptCount = Math.min(
                prompts.size(),
                Math.max(nextPromptIndex, verifiedSummary.verifiedCount)
            );
            boolean recovered = projectRepository.updateWorkflowArtifacts(projectId, current -> {
                current.put("metaAiNextPromptIndex", recoveredPromptCount);
                current.put("metaAiPromptCount", prompts.size());
                if (recoveredPromptCount > current.optInt("metaAiPendingPromptIndex", -1)) {
                    current.remove("metaAiPendingPromptIndex");
                    current.remove("metaAiPendingPromptText");
                    current.remove("metaAiPendingDownload");
                }
            });
            if (recovered && recoveredPromptCount >= prompts.size()) {
                return StepOutcome.completed(
                    "All " + prompts.size() + " Meta AI prompts completed; "
                        + verifiedSummary.verifiedCount + " images saved and SHA-256 verified."
                );
            }
            if (recovered) {
                return StepOutcome.waitingUser(
                    "पहले से सेव image verify हुई। अगला prompt " + (recoveredPromptCount + 1)
                        + "/" + prompts.size() + " बाकी है।",
                    "META_AI_NEXT_PROMPT_READY",
                    "Meta AI में prompt composer पर लौटें और JARVIS में Confirm Step दबाएँ।"
                );
            }
        }

        String failMsg = !importResult.failureNotes.isEmpty()
            ? importResult.failureNotes
            : (!verifiedSummary.failureDetail.isEmpty()
                ? verifiedSummary.failureDetail
                : "Copied image verification failed.");
        return StepOutcome.waitingUser(
            "नई Meta AI image का decode/size/SHA-256 सत्यापन विफल रहा: " + failMsg,
            "IMAGE_ARTIFACT_VERIFICATION_FAILED",
            "Meta AI में valid image दोबारा डाउनलोड करें या '🖼 Import Images' से चुनें।"
        );
    }

    private boolean savePendingPrompt(String projectId, int index, String prompt) {
        return projectRepository.updateWorkflowArtifacts(projectId, current -> {
            current.put("metaAiPendingPromptIndex", index);
            current.put("metaAiPendingPromptText", prompt);
        });
    }

    static boolean matchesCurrentCard(List<UiElementInfo> nodes, List<String> prompts, int index) {
        UiElementInfo card = MetaAiViewerControls.imageCard(nodes);
        if (card == null || index < 0 || index >= prompts.size()) return false;
        String expected = prompts.get(index).trim();
        for (UiElementInfo e : nodes) {
            if (e == null || e.editable || !MetaAiViewerControls.hasBounds(e)
                || e.bottom > card.top) continue;
            String visible = e.text.trim();
            if (visible.endsWith("...")) visible = visible.substring(0,visible.length()-3).trim();
            if (visible.endsWith("…")) visible = visible.substring(0,visible.length()-1).trim();
            if (visible.length() < 40 || !expected.startsWith(visible)) continue;
            int matches = 0;
            for (String p : prompts) if (p.trim().startsWith(visible)) matches++;
            if (matches == 1) return true;
        }
        return false;
    }

    private DownloadDiscoveryResult waitForGenerationAndFindDownloadButton(String expectedPrompt) {
        // Meta AI reveals the Download/Share toolbar only after opening the
        // generated artwork. Open the large generated image once, then rescan.
        long deadline = System.currentTimeMillis() + Math.max(0L, generationWaitMs);
        int imageOpenAttempts = 0;
        long lastImageOpenAt = 0L;
        long lastVisualDownloadAt = 0L;
        while (true) {
            if (pollIntervalMs > 0L) {
                try {
                    Thread.sleep(Math.max(400L, pollIntervalMs));
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return DownloadDiscoveryResult.empty();
                }
            }
            ActionOutcome inspect = driver.inspectScreen("meta_ai");
            if (!inspect.ok) {
                if (System.currentTimeMillis() >= deadline) return DownloadDiscoveryResult.empty();
                continue;
            }
            if (UiCheckHelper.isWrongForegroundForMetaAi(inspect.targetPackage)
                || UiCheckHelper.isChromeUrlOrWrongPageForMetaAi(inspect.targetPackage, inspect.elements)) {
                return DownloadDiscoveryResult.blocked(
                    "WRONG_FOREGROUND_APP_ACTIVE",
                    "प्रतीक्षा के दौरान Meta AI foreground से हट गया (" + inspect.targetPackage + ")।"
                );
            }
            if (UiCheckHelper.containsLoginOrCaptcha(inspect.elements)) {
                return DownloadDiscoveryResult.blocked(
                    "LOGIN_OR_CAPTCHA_REQUIRED",
                    "Meta AI पर Login / CAPTCHA सत्यापन दिखाई दिया।"
                );
            }
            String err = UiCheckHelper.detectBlockingErrorText(inspect.elements);
            if (!err.isEmpty()) {
                return DownloadDiscoveryResult.blocked(
                    "META_AI_ERROR_DETECTED",
                    "Meta AI स्क्रीन पर त्रुटि दिखी: " + err
                );
            }
            if (!UiCheckHelper.isGenerationStillInProgress(inspect.elements)) {
                UiElementInfo downloadBtn = findDownloadButton(inspect.elements);
                if (downloadBtn != null) return DownloadDiscoveryResult.found(downloadBtn);
                // Some native viewer variants omit Share and expose no named Download node.
                // The driver verifies both fullscreen glyphs from pixels before a tap.
                if (System.currentTimeMillis()-lastVisualDownloadAt >= 2000L) {
                    lastVisualDownloadAt=System.currentTimeMillis();
                    ActionOutcome visual = driver.findMetaAiVisualDownload();
                    if (visual.ok && visual.elements.size() == 1
                        && MetaAiViewerControls.hasBounds(visual.elements.get(0))) {
                        return DownloadDiscoveryResult.found(visual.elements.get(0));
                    }
                }
                if (!MetaAiViewerControls.isViewer(inspect.elements)
                    && !MetaAiViewerControls.hasImageEditComposer(inspect.elements)
                    && MetaAiViewerControls.shareAnchor(inspect.elements) == null
                    && imageOpenAttempts < 3
                    && System.currentTimeMillis() - lastImageOpenAt >= 2000L) {
                    UiElementInfo image = MetaAiViewerControls.imageCard(inspect.elements);
                    if (image == null) image = findGeneratedImage(inspect.elements);
                    if (image == null) {
                        ActionOutcome visualImage = driver.findMetaAiVisualImage(expectedPrompt);
                        if (visualImage.ok && visualImage.elements.size() == 1
                            && MetaAiViewerControls.hasBounds(visualImage.elements.get(0))) {
                            image = visualImage.elements.get(0);
                        }
                    }
                    if (image != null) {
                        float x = (image.left + image.right) / 2.0f;
                        float y = (image.top + image.bottom) / 2.0f;
                        driver.tapAt(x, y, "meta_ai");
                        imageOpenAttempts++;
                        lastImageOpenAt = System.currentTimeMillis();
                    }
                }
            }
            if (System.currentTimeMillis() >= deadline) return DownloadDiscoveryResult.empty();
        }
    }

    private static UiElementInfo findGeneratedImage(List<UiElementInfo> elements) {
        if (elements == null) return null;
        UiElementInfo best = null;
        long bestArea = 0L;
        for (UiElementInfo el : elements) {
            if (el == null || !el.enabled || el.editable || el.left < 0 || el.top < 0) continue;
            String cls = el.className == null ? "" : el.className.toLowerCase(Locale.ROOT);
            String identity = ((el.viewId == null ? "" : el.viewId) + " "
                + (el.contentDesc == null ? "" : el.contentDesc) + " "
                + (el.text == null ? "" : el.text)).toLowerCase(Locale.ROOT);
            if (!cls.contains("imageview") || identity.contains("avatar")
                || identity.contains("profile") || identity.contains("logo")) continue;
            int width = el.right - el.left;
            int height = el.bottom - el.top;
            long area = (long) width * (long) height;
            if (width < 180 || height < 150 || area < 60000L
                || width < height * 1.35 || width > height * 2.25) continue;
            if (area > bestArea) {
                best = el;
                bestArea = area;
            }
        }
        return best;
    }

    private ImageVerificationSummary verifyPersistedImages(String projectId, JSONObject artifacts) {
        if (artifacts == null) {
            return new ImageVerificationSummary(0, false, "");
        }
        JSONArray images = artifacts.optJSONArray("generatedImages");
        if (images == null || images.length() == 0) {
            return new ImageVerificationSummary(0, false, "");
        }
        int verifiedCount = 0;
        for (int i = 0; i < images.length(); i++) {
            JSONObject entry = images.optJSONObject(i);
            if (entry == null) {
                return new ImageVerificationSummary(verifiedCount, false, "Invalid image artifact record.");
            }
            String path = entry.optString("relativePath", entry.optString("filePath", ""));
            String expectedSha = entry.optString("sha256", "");
            File resolved = projectRepository.resolveArtifactFile(projectId, path);
            ArtifactCheckResult check = artifactVerifier.verifyImageFile(resolved, expectedSha);
            if (!check.verified) {
                return new ImageVerificationSummary(
                    verifiedCount,
                    false,
                    "Image #" + (i + 1) + ": " + check.detail
                );
            }
            verifiedCount++;
        }
        return new ImageVerificationSummary(verifiedCount, verifiedCount > 0, "");
    }

    /**
     * Reject transient UI/status strings accidentally captured from ChatGPT instead
     * of the actual scene image prompt. Keep the original prompt text unchanged.
     */
    private static String findInvalidImagePrompt(JSONObject artifacts) {
        if (artifacts == null) return "";
        JSONArray arr = artifacts.optJSONArray("chatgptImagePrompts");
        if (arr != null) {
            for (int i = 0; i < arr.length(); i++) {
                String value = arr.optString(i, "").trim();
                if (isStatusPlaceholder(value)) return String.valueOf(i + 1);
            }
        } else {
            String raw = artifacts.optString("chatgptImagePromptsRaw", "").trim();
            if (!raw.isEmpty() && isStatusPlaceholder(raw)) return "1";
        }
        return "";
    }

    static boolean isStatusPlaceholder(String value) {
        if (value == null || value.trim().isEmpty()) return true;
        if (ChatGptStepAutomation.isStatusPlaceholder(value)
            || ChatGptStepAutomation.isGenericConversationalReply(value)) {
            return true;
        }
        String trimmed = value.trim();
        if ((trimmed.startsWith("{") && trimmed.endsWith("}"))
            || (trimmed.startsWith("[") && trimmed.endsWith("]"))) {
            return true;
        }
        return trimmed.equals(MetaAiImageTestRunner.DEFAULT_TEST_PROMPT);
    }

    static List<String> readSavedImagePrompts(JSONObject artifacts) {
        List<String> list = new ArrayList<>();
        if (artifacts == null) {
            return list;
        }
        // Meta AI receives only parsed, scene-ordered prompt strings.
        // Raw ChatGPT capture may contain JSON, UI text, the original instruction,
        // or a transient status, so it must never be submitted as an image prompt.
        JSONArray arr = artifacts.optJSONArray("chatgptImagePrompts");
        if (arr == null) {
            return list;
        }
        for (int i = 0; i < arr.length(); i++) {
            String item = arr.optString(i, "").trim();
            if (item.isEmpty() || isStatusPlaceholder(item)) {
                return new ArrayList<>();
            }
            list.add(item);
        }
        return list;
    }

    static UiElementInfo findDownloadButton(List<UiElementInfo> elements) {
        if (elements == null) {
            return null;
        }
        UiElementInfo best = null;
        int bestScore = 0;
        for (UiElementInfo el : elements) {
            if (el == null || !el.enabled || el.editable) {
                continue;
            }
            boolean hasActionIdentity = el.clickable
                || (el.viewId != null && !el.viewId.isEmpty())
                || (el.contentDesc != null && !el.contentDesc.isEmpty());
            if (!hasActionIdentity) {
                continue;
            }
            String combined = ((el.text == null ? "" : el.text) + " "
                + (el.contentDesc == null ? "" : el.contentDesc) + " "
                + (el.viewId == null ? "" : el.viewId)).toLowerCase(Locale.ROOT).trim();
            // Never confuse the viewer's Done/Share/Close controls or generic
            // "Save" actions with the actual image-download command.
            if (combined.contains("upload")
                || combined.contains("download app")
                || combined.contains("download chrome")
                || combined.contains("save draft")
                || combined.contains("done")
                || combined.contains("share")
                || combined.contains("cancel")
                || combined.contains("close")
                || combined.equals("save")
                || combined.endsWith(":save")
                || combined.endsWith("/save")) {
                continue;
            }
            int score = 0;
            if (combined.contains("download image") || combined.contains("download photo")
                || combined.contains("save image") || combined.contains("save photo")
                || combined.contains("save to device")
                || combined.contains("download_media") || combined.contains("download_image")
                || combined.contains("download_button") || combined.contains("save_image")
                || combined.contains("डाउनलोड")) {
                score = 3;
            } else if ("download".equalsIgnoreCase(el.text.trim())
                || "download".equalsIgnoreCase(el.contentDesc.trim())
                || combined.equals("download") || combined.endsWith(":download")
                || combined.endsWith("/download")) {
                score = 2;
            }
            if (score > bestScore) {
                best = el;
                bestScore = score;
            }
        }
        return best;
    }

    private static MediaPermissionController defaultGrantedController() {
        return new MediaPermissionController() {
            @Override
            public PermissionStatus checkStatus() {
                return PermissionStatus.FULL_GRANTED;
            }

            @Override
            public boolean requestPermission() {
                return false;
            }
        };
    }

    private static MediaScanner defaultEmptyMediaScanner() {
        return new MediaScanner() {
            @Override
            public MediaBaseline captureBaseline() {
                return new MediaBaseline(System.currentTimeMillis(), Collections.emptySet());
            }

            @Override
            public List<DiscoveredImage> findNewImagesSince(MediaBaseline baseline, long timeoutMs) {
                return Collections.emptyList();
            }
        };
    }

    private static final class DownloadDiscoveryResult {
        final UiElementInfo downloadButton;
        final String blockingReason;
        final String blockingDetail;

        private DownloadDiscoveryResult(
            UiElementInfo downloadButton,
            String blockingReason,
            String blockingDetail
        ) {
            this.downloadButton = downloadButton;
            this.blockingReason = blockingReason;
            this.blockingDetail = blockingDetail;
        }

        static DownloadDiscoveryResult found(UiElementInfo button) {
            return new DownloadDiscoveryResult(button, null, null);
        }

        static DownloadDiscoveryResult blocked(String reason, String detail) {
            return new DownloadDiscoveryResult(null, reason, detail);
        }

        static DownloadDiscoveryResult empty() {
            return new DownloadDiscoveryResult(null, null, null);
        }
    }

    private static final class ImageVerificationSummary {
        final int verifiedCount;
        final boolean allValid;
        final String failureDetail;

        ImageVerificationSummary(int verifiedCount, boolean allValid, String failureDetail) {
            this.verifiedCount = verifiedCount;
            this.allValid = allValid;
            this.failureDetail = failureDetail;
        }
    }
}
