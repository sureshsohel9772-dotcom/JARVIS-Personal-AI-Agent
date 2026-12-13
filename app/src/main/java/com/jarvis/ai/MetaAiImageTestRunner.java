package com.jarvis.ai;

import com.jarvis.ai.AutomationDriver.ActionOutcome;
import com.jarvis.ai.AutomationDriver.UiElementInfo;
import java.util.List;
import java.util.Locale;

/**
 * Executes a real, UI-verified Meta AI image-generation test via the Accessibility bridge:
 * 1. Verifies Accessibility Service registration & active connection.
 * 2. Verifies a native Meta AI package is available (no Chrome/LLM fallback fakery).
 * 3. Launches native Meta AI app and waits for Meta AI foreground window.
 * 4. Inspects visible UI elements, rejects login/CAPTCHA/blocking errors, and requires a real editable prompt field.
 * 5. Enters & verifies the prompt text, locates & clicks an enabled Send/Generate button, and verifies post-send UI confirmation.
 * Returns COMPLETED ONLY when post-send UI confirmation succeeds; otherwise returns WAITING_USER or ERROR.
 */
public class MetaAiImageTestRunner {

    public static final String DEFAULT_TEST_PROMPT =
        "Create a realistic 16:9 sunset over snow-capped mountains infographic";

    private static final long DEFAULT_FOREGROUND_TIMEOUT_MS = 8000L;
    private static final long DEFAULT_CONFIRM_TIMEOUT_MS = 3500L;
    private static final long DEFAULT_POLL_INTERVAL_MS = 500L;

    public enum Status {
        COMPLETED,
        WAITING_USER,
        ERROR
    }

    public static final class ImageTestResult {
        public final boolean ok;
        public final Status status;
        public final String code;
        public final String detail;
        public final String instruction;
        public final String targetPackage;
        public final String promptUsed;
        public final boolean appOpened;
        public final boolean promptEntered;
        public final boolean sendClicked;
        public final boolean uiConfirmed;
        public final String confirmationSignal;

        private ImageTestResult(
            boolean ok,
            Status status,
            String code,
            String detail,
            String instruction,
            String targetPackage,
            String promptUsed,
            boolean appOpened,
            boolean promptEntered,
            boolean sendClicked,
            boolean uiConfirmed,
            String confirmationSignal
        ) {
            this.ok = ok;
            this.status = status != null ? status : Status.ERROR;
            this.code = code != null ? code : "";
            this.detail = detail != null ? detail : "";
            this.instruction = instruction != null ? instruction : "";
            this.targetPackage = targetPackage != null ? targetPackage : "";
            this.promptUsed = promptUsed != null ? promptUsed : "";
            this.appOpened = appOpened;
            this.promptEntered = promptEntered;
            this.sendClicked = sendClicked;
            this.uiConfirmed = uiConfirmed;
            this.confirmationSignal = confirmationSignal != null ? confirmationSignal : "";
        }

        public static ImageTestResult completed(
            String targetPackage,
            String promptUsed,
            String confirmationSignal,
            String detail
        ) {
            return new ImageTestResult(
                true,
                Status.COMPLETED,
                "META_AI_IMAGE_TEST_CONFIRMED",
                detail,
                "",
                targetPackage,
                promptUsed,
                true,
                true,
                true,
                true,
                confirmationSignal
            );
        }

        public static ImageTestResult waitingUser(
            String code,
            String detail,
            String instruction,
            String targetPackage,
            String promptUsed,
            boolean appOpened,
            boolean promptEntered,
            boolean sendClicked
        ) {
            return new ImageTestResult(
                false,
                Status.WAITING_USER,
                code,
                detail,
                instruction,
                targetPackage,
                promptUsed,
                appOpened,
                promptEntered,
                sendClicked,
                false,
                ""
            );
        }

        public static ImageTestResult error(
            String code,
            String detail,
            String instruction,
            String targetPackage,
            String promptUsed,
            boolean appOpened,
            boolean promptEntered,
            boolean sendClicked
        ) {
            return new ImageTestResult(
                false,
                Status.ERROR,
                code,
                detail,
                instruction,
                targetPackage,
                promptUsed,
                appOpened,
                promptEntered,
                sendClicked,
                false,
                ""
            );
        }
    }

    private final AutomationDriver driver;
    private final long foregroundTimeoutMs;
    private final long postSendConfirmTimeoutMs;
    private final long pollIntervalMs;

    public MetaAiImageTestRunner(AutomationDriver driver) {
        this(driver, DEFAULT_FOREGROUND_TIMEOUT_MS, DEFAULT_CONFIRM_TIMEOUT_MS, DEFAULT_POLL_INTERVAL_MS);
    }

    public MetaAiImageTestRunner(
        AutomationDriver driver,
        long foregroundTimeoutMs,
        long postSendConfirmTimeoutMs,
        long pollIntervalMs
    ) {
        if (driver == null) {
            throw new IllegalArgumentException("AutomationDriver is required.");
        }
        this.driver = driver;
        this.foregroundTimeoutMs = Math.max(0L, foregroundTimeoutMs);
        this.postSendConfirmTimeoutMs = Math.max(0L, postSendConfirmTimeoutMs);
        this.pollIntervalMs = Math.max(0L, pollIntervalMs);
    }

    public ImageTestResult execute(String rawPrompt) {
        String prompt = (rawPrompt != null && !rawPrompt.trim().isEmpty())
            ? rawPrompt.trim()
            : DEFAULT_TEST_PROMPT;

        if (!driver.isAccessibilityRegistered()) {
            return ImageTestResult.error(
                JarvisBridge.CODE_SERVICE_NOT_REGISTERED,
                JarvisBridge.DIAGNOSTIC_UNAVAILABLE_DETAIL,
                "इस build में Accessibility Service उपलब्ध नहीं है।",
                "",
                prompt,
                false,
                false,
                false
            );
        }

        if (!driver.isAccessibilityConnected()) {
            return ImageTestResult.waitingUser(
                "ACCESSIBILITY_DISCONNECTED",
                "JARVIS Accessibility Service चालू या connected नहीं है, इसलिए Meta AI UI automation नहीं चल सकता।",
                "Android Settings > Accessibility > JARVIS चालू करें और फिर दोबारा चलाएँ।",
                "",
                prompt,
                false,
                false,
                false
            );
        }

        String verifiedPkg = driver.getVerifiedPackage("meta_ai");
        if (verifiedPkg == null || verifiedPkg.trim().isEmpty()) {
            return ImageTestResult.error(
                "TARGET_APP_UNAVAILABLE",
                "इस डिवाइस पर वास्तविक Meta AI ऐप (" + JarvisBridge.PKG_META_AI_OFFICIAL + ") इंस्टॉल या सत्यापित नहीं मिला।",
                "Meta AI ऐप इंस्टॉल करें या Accessibility Dashboard में Verify Apps से उसका package ID कन्फर्म करें।",
                "",
                prompt,
                false,
                false,
                false
            );
        }

        boolean launched = driver.launchApp("meta_ai");
        if (!launched) {
            return ImageTestResult.error(
                "META_AI_LAUNCH_FAILED",
                "Meta AI ऐप (" + verifiedPkg + ") Android Accessibility Bridge से लॉन्च नहीं हो सका।",
                "Meta AI ऐप की उपलब्धता जाँचें और दोबारा प्रयास करें।",
                verifiedPkg,
                prompt,
                false,
                false,
                false
            );
        }

        ActionOutcome fg = driver.waitForForeground("meta_ai", foregroundTimeoutMs);
        if (!fg.ok) {
            return ImageTestResult.waitingUser(
                "META_AI_FOREGROUND_TIMEOUT",
                "Meta AI (" + verifiedPkg + ") लॉन्च किया गया, लेकिन निर्धारित समय में foreground UI स्क्रीन की पुष्टि नहीं हुई (" + fg.detail + ")।",
                "Meta AI स्क्रीन सामने खोलें और Accessibility कनेक्शन की जाँच करें।",
                !fg.targetPackage.isEmpty() ? fg.targetPackage : verifiedPkg,
                prompt,
                false,
                false,
                false
            );
        }

        String activePkg = !fg.targetPackage.isEmpty() ? fg.targetPackage : verifiedPkg;
        if (activePkg.startsWith("com.jarvis.ai")) {
            return ImageTestResult.error(
                "TARGET_APP_UNAVAILABLE",
                "Meta AI foreground में नहीं आया (सक्रिय विंडो अभी भी " + activePkg + " है)।",
                "सुनिश्चित करें कि Meta AI ऐप खुल सके।",
                activePkg,
                prompt,
                false,
                false,
                false
            );
        }

        if (UiCheckHelper.containsLoginOrCaptcha(fg.elements)) {
            return ImageTestResult.waitingUser(
                "LOGIN_OR_CAPTCHA_REQUIRED",
                "Meta AI खुल गया (" + activePkg + "), लेकिन स्क्रीन पर Login / CAPTCHA सत्यापन दिखाई दिया। Image generation शुरू नहीं की गई।",
                "Meta AI में Login/CAPTCHA पूरा करें और फिर टेस्ट दोबारा चलाएँ।",
                activePkg,
                prompt,
                true,
                false,
                false
            );
        }

        String screenError = UiCheckHelper.detectBlockingErrorText(fg.elements);
        if (!screenError.isEmpty()) {
            return ImageTestResult.error(
                "META_AI_ERROR_DETECTED",
                "Meta AI स्क्रीन पर त्रुटि दिखी: " + screenError,
                "Meta AI ऐप में त्रुटि हल करके दोबारा प्रयास करें।",
                activePkg,
                prompt,
                true,
                false,
                false
            );
        }

        UiElementInfo inputField = UiCheckHelper.findPromptInputField(fg.elements);
        if (inputField == null) {
            return ImageTestResult.waitingUser(
                "INPUT_SELECTOR_NOT_FOUND",
                "Meta AI ऐप खुल गया (" + activePkg + "), लेकिन chat/image prompt input box का UI selector नहीं मिला। केवल ऐप खुलने पर image generation success नहीं मानी गई।",
                "Meta AI में चैट/Imagine स्क्रीन खोलें जहाँ prompt बॉक्स दिखे, फिर दोबारा प्रयास करें।",
                activePkg,
                prompt,
                true,
                false,
                false
            );
        }

        ActionOutcome typed = driver.setText(
            inputField.viewId,
            inputField.contentDesc,
            UiCheckHelper.resolveInputSelectorText(inputField),
            prompt,
            "meta_ai"
        );
        if (!typed.ok) {
            return ImageTestResult.error(
                "PROMPT_INPUT_FAILED",
                "Meta AI खुला (" + activePkg + "), लेकिन prompt text डालना/सत्यापित करना विफल रहा (" + typed.detail + ")।",
                "Meta AI input box सक्रिय है या नहीं यह जाँचें और दोबारा प्रयास करें।",
                activePkg,
                prompt,
                true,
                false,
                false
            );
        }

        ActionOutcome postType = driver.inspectScreen("meta_ai");
        if (!postType.ok) {
            return ImageTestResult.waitingUser(
                "POST_TYPE_INSPECT_FAILED",
                "Prompt डाला गया, लेकिन Send बटन की पुष्टि के लिए स्क्रीन inspect नहीं हो सकी (" + postType.detail + ")।",
                "Meta AI स्क्रीन पर रहें और Send बटन की जाँच करें।",
                activePkg,
                prompt,
                true,
                true,
                false
            );
        }

        if (UiCheckHelper.containsLoginOrCaptcha(postType.elements)) {
            return ImageTestResult.waitingUser(
                "LOGIN_OR_CAPTCHA_REQUIRED",
                "Prompt डालने के बाद Meta AI पर Login / CAPTCHA सत्यापन दिखाई दिया।",
                "Login/CAPTCHA पूरा करके दोबारा चलाएँ।",
                activePkg,
                prompt,
                true,
                true,
                false
            );
        }

        String postTypeError = UiCheckHelper.detectBlockingErrorText(postType.elements);
        if (!postTypeError.isEmpty()) {
            return ImageTestResult.error(
                "META_AI_ERROR_DETECTED",
                "Prompt डालने के बाद Meta AI स्क्रीन पर त्रुटि दिखी: " + postTypeError,
                "Meta AI त्रुटि हल करके दोबारा चलाएँ।",
                activePkg,
                prompt,
                true,
                true,
                false
            );
        }

        UiElementInfo sendBtn = UiCheckHelper.findEnabledSendButton(postType.elements);
        if (sendBtn == null) {
            return ImageTestResult.waitingUser(
                "SEND_BUTTON_NOT_CONFIRMED",
                "Meta AI में prompt डाला गया (" + activePkg + "), लेकिन सक्रिय Send / Generate बटन selector उपलब्ध नहीं मिला।",
                "Meta AI स्क्रीन पर Send बटन जाँचें; बिना UI confirmation success नहीं दिखाई जाएगी।",
                activePkg,
                prompt,
                true,
                true,
                false
            );
        }

        ActionOutcome clicked = driver.click(
            sendBtn.viewId,
            sendBtn.contentDesc,
            sendBtn.text,
            "meta_ai"
        );
        if (!clicked.ok) {
            return ImageTestResult.error(
                "SEND_CLICK_FAILED",
                "Send / Generate बटन पर क्लिक विफल रहा (" + clicked.detail + ")।",
                "Meta AI में Send बटन उपलब्ध है या नहीं जाँचें।",
                activePkg,
                prompt,
                true,
                true,
                false
            );
        }

        return verifyPostSendUiConfirmation(activePkg, prompt);
    }

    private ImageTestResult verifyPostSendUiConfirmation(String activePkg, String prompt) {
        long deadline = System.currentTimeMillis() + postSendConfirmTimeoutMs;
        int attempts = 0;

        while (attempts == 0 || System.currentTimeMillis() <= deadline) {
            if (attempts > 0 && pollIntervalMs > 0L) {
                try {
                    Thread.sleep(pollIntervalMs);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    break;
                }
            } else if (attempts == 0 && pollIntervalMs > 0L) {
                try {
                    Thread.sleep(Math.min(pollIntervalMs, 350L));
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
            attempts++;

            ActionOutcome inspect = driver.inspectScreen("meta_ai");
            if (!inspect.ok) {
                if (System.currentTimeMillis() > deadline || postSendConfirmTimeoutMs == 0L) {
                    return ImageTestResult.waitingUser(
                        "POST_SEND_CONFIRMATION_UNAVAILABLE",
                        "Meta AI में Send क्लिक किया गया (" + activePkg + "), लेकिन post-send UI confirmation inspect नहीं हो सकी (" + inspect.detail + ")।",
                        "Meta AI स्क्रीन पर जाँचें कि image generation शुरू हुई या नहीं।",
                        activePkg,
                        prompt,
                        true,
                        true,
                        true
                    );
                }
                continue;
            }

            if (UiCheckHelper.containsLoginOrCaptcha(inspect.elements)) {
                return ImageTestResult.waitingUser(
                    "LOGIN_OR_CAPTCHA_REQUIRED",
                    "Send के बाद Meta AI ने Login / CAPTCHA सत्यापन माँगा।",
                    "Login/CAPTCHA पूरा करें और दोबारा जाँचें।",
                    activePkg,
                    prompt,
                    true,
                    true,
                    true
                );
            }

            String postSendError = UiCheckHelper.detectBlockingErrorText(inspect.elements);
            if (!postSendError.isEmpty()) {
                return ImageTestResult.error(
                    "META_AI_ERROR_DETECTED",
                    "Send के बाद Meta AI पर त्रुटि दिखी: " + postSendError,
                    "Meta AI त्रुटि हल करके दोबारा चलाएँ।",
                    activePkg,
                    prompt,
                    true,
                    true,
                    true
                );
            }

            String signal = evaluatePostSendConfirmation(inspect.elements, prompt);
            if (!signal.isEmpty()) {
                return ImageTestResult.completed(
                    activePkg,
                    prompt,
                    signal,
                    "Meta AI (" + activePkg + ") में prompt डाला गया, Send क्लिक हुआ और UI से पुष्टि मिली (" + signal + ")।"
                );
            }

            if (postSendConfirmTimeoutMs == 0L) {
                break;
            }
        }

        return ImageTestResult.waitingUser(
            "SEND_NOT_CONFIRMED",
            "Meta AI (" + activePkg + ") में Send बटन क्लिक हुआ, लेकिन अभी UI पर generation/submission (Generating / Stop / Download / Send state change) की पुष्टि नहीं मिली।",
            "कृपया Meta AI स्क्रीन पर जाँचें कि prompt सबमिट हुआ या नहीं।",
            activePkg,
            prompt,
            true,
            true,
            true
        );
    }

    static String evaluatePostSendConfirmation(List<UiElementInfo> elements, String submittedPrompt) {
        if (elements == null || elements.isEmpty()) {
            return "";
        }
        if (UiCheckHelper.isGenerationStillInProgress(elements)) {
            return "generation_in_progress";
        }
        for (UiElementInfo el : elements) {
            if (el == null || !el.enabled) {
                continue;
            }
            String combined = (el.text + " " + el.contentDesc + " " + el.viewId)
                .toLowerCase(Locale.ROOT);
            if (combined.contains("download") || combined.contains("save image")) {
                return "download_ready";
            }
            if (!el.editable && (combined.contains("creating")
                || combined.contains("generating")
                || combined.contains("imagined"))) {
                return "status_text_visible";
            }
        }

        String promptPrefix = "";
        if (submittedPrompt != null) {
            String trimmed = submittedPrompt.trim().toLowerCase(Locale.ROOT);
            promptPrefix = trimmed.length() > 16 ? trimmed.substring(0, 16) : trimmed;
        }
        if (promptPrefix.length() >= 8) {
            for (UiElementInfo el : elements) {
                if (el == null || el.editable) {
                    continue;
                }
                String nodeText = (el.text + " " + el.contentDesc).toLowerCase(Locale.ROOT);
                if (nodeText.contains(promptPrefix)) {
                    return "prompt_submitted_in_feed";
                }
            }
        }

        boolean hasEditableInput = UiCheckHelper.findPromptInputField(elements) != null;
        boolean hasEnabledSend = UiCheckHelper.findEnabledSendButton(elements) != null;
        if (hasEditableInput && !hasEnabledSend) {
            return "composer_reset_after_send";
        }

        return "";
    }
}
