package com.jarvis.ai;

import java.util.ArrayList;
import java.util.List;

/**
 * Pure Java abstraction over cross-app launching, foreground waiting, Accessibility UI inspection,
 * verified input/clicks, and visible non-sensitive response capture.
 * Enables deterministic JVM unit testing separately from physical-device Accessibility testing.
 */
public interface AutomationDriver {

    final class UiElementInfo {
        public final String viewId;
        public final String className;
        public final String contentDesc;
        public final String text;
        public final String hintText;
        public final boolean clickable;
        public final boolean editable;
        public final boolean scrollable;
        /** True when the node advertises Android ACTION_SCROLL_FORWARD. */
        public final boolean canScrollForward;
        public final boolean enabled;
        public final int left;
        public final int top;
        public final int right;
        public final int bottom;
        final FlowPromptReadback flowPromptReadback;
        final boolean flowSelected;
        final boolean flowChecked;
        final String flowControlState;
        final MetaAiMessageReadback metaAiMessageReadback;
        final boolean metaAiComposerHasText;
        final boolean metaAiFocusedEditor;

        public UiElementInfo(
            String viewId,
            String className,
            String contentDesc,
            String text,
            boolean clickable,
            boolean editable,
            boolean scrollable,
            boolean enabled
        ) {
            this(viewId, className, contentDesc, text, "", clickable, editable, scrollable, enabled, 0, 0, 0, 0);
        }

        public UiElementInfo(
            String viewId,
            String className,
            String contentDesc,
            String text,
            String hintText,
            boolean clickable,
            boolean editable,
            boolean scrollable,
            boolean enabled
        ) {
            this(viewId, className, contentDesc, text, hintText, clickable, editable, scrollable, enabled, 0, 0, 0, 0);
        }

        public UiElementInfo(
            String viewId, String className, String contentDesc, String text, String hintText,
            boolean clickable, boolean editable, boolean scrollable, boolean enabled, boolean canScrollForward
        ) {
            this(viewId, className, contentDesc, text, hintText, clickable, editable, scrollable,
                enabled, 0, 0, 0, 0, canScrollForward);
        }

        public UiElementInfo(
            String viewId,
            String className,
            String contentDesc,
            String text,
            String hintText,
            boolean clickable,
            boolean editable,
            boolean scrollable,
            boolean enabled,
            int left,
            int top,
            int right,
            int bottom
        ) {
            this(viewId, className, contentDesc, text, hintText, clickable, editable,
                scrollable, enabled, left, top, right, bottom, false);
        }

        public UiElementInfo(
            String viewId,
            String className,
            String contentDesc,
            String text,
            String hintText,
            boolean clickable,
            boolean editable,
            boolean scrollable,
            boolean enabled,
            int left,
            int top,
            int right,
            int bottom,
            boolean canScrollForward
        ) {
            this(viewId, className, contentDesc, text, hintText, clickable, editable, scrollable,
                enabled, left, top, right, bottom, canScrollForward, null);
        }

        UiElementInfo(
            String viewId, String className, String contentDesc, String text, String hintText,
            boolean clickable, boolean editable, boolean scrollable, boolean enabled,
            int left, int top, int right, int bottom, boolean canScrollForward,
            FlowPromptReadback flowPromptReadback
        ) {
            this(viewId, className, contentDesc, text, hintText, clickable, editable, scrollable,
                enabled, left, top, right, bottom, canScrollForward, flowPromptReadback, false, false, "");
        }

        UiElementInfo(
            String viewId, String className, String contentDesc, String text, String hintText,
            boolean clickable, boolean editable, boolean scrollable, boolean enabled,
            int left, int top, int right, int bottom, boolean canScrollForward,
            FlowPromptReadback flowPromptReadback, boolean flowSelected, boolean flowChecked, String flowControlState
        ) {
            this(viewId,className,contentDesc,text,hintText,clickable,editable,scrollable,enabled,
                left,top,right,bottom,canScrollForward,flowPromptReadback,flowSelected,flowChecked,flowControlState,null,false);
        }

        UiElementInfo(
            String viewId, String className, String contentDesc, String text, String hintText,
            boolean clickable, boolean editable, boolean scrollable, boolean enabled,
            int left, int top, int right, int bottom, boolean canScrollForward,
            FlowPromptReadback flowPromptReadback, boolean flowSelected, boolean flowChecked, String flowControlState,
            MetaAiMessageReadback metaAiMessageReadback, boolean metaAiComposerHasText
        ) {
            this(viewId,className,contentDesc,text,hintText,clickable,editable,scrollable,enabled,
                left,top,right,bottom,canScrollForward,flowPromptReadback,flowSelected,flowChecked,
                flowControlState,metaAiMessageReadback,metaAiComposerHasText,false);
        }

        UiElementInfo(
            String viewId, String className, String contentDesc, String text, String hintText,
            boolean clickable, boolean editable, boolean scrollable, boolean enabled,
            int left, int top, int right, int bottom, boolean canScrollForward,
            FlowPromptReadback flowPromptReadback, boolean flowSelected, boolean flowChecked, String flowControlState,
            MetaAiMessageReadback metaAiMessageReadback, boolean metaAiComposerHasText, boolean metaAiFocusedEditor
        ) {
            this.metaAiMessageReadback=metaAiMessageReadback;
            this.metaAiComposerHasText=metaAiComposerHasText;
            this.metaAiFocusedEditor=metaAiFocusedEditor;
            this.flowPromptReadback = flowPromptReadback;
            this.flowSelected = flowSelected;
            this.flowChecked = flowChecked;
            this.flowControlState = flowControlState == null ? "" : flowControlState;
            this.viewId = viewId != null ? viewId : "";
            this.className = className != null ? className : "";
            this.contentDesc = contentDesc != null ? contentDesc : "";
            this.text = text != null ? text : "";
            this.hintText = hintText != null ? hintText : "";
            this.clickable = clickable;
            this.editable = editable;
            this.scrollable = scrollable;
            this.canScrollForward = canScrollForward;
            this.enabled = enabled;
            this.left = left;
            this.top = top;
            this.right = right;
            this.bottom = bottom;
        }
    }

    final class ActionOutcome {
        public final boolean ok;
        public final String code;
        public final String detail;
        public final String targetPackage;
        public final List<UiElementInfo> elements;
        public final String capturedText;
        public final List<ChatGptResponseExtractor.ResponseSegment> segments;
        public final int screenWidth;
        public final int screenHeight;
        public final int composerTopY;
        public final boolean pendingOnly;
        public final boolean userPromptOnly;

        private ActionOutcome(
            boolean ok,
            String code,
            String detail,
            String targetPackage,
            List<UiElementInfo> elements,
            String capturedText,
            List<ChatGptResponseExtractor.ResponseSegment> segments,
            int screenWidth,
            int screenHeight,
            int composerTopY,
            boolean pendingOnly,
            boolean userPromptOnly
        ) {
            this.ok = ok;
            this.code = code != null ? code : "";
            this.detail = detail != null ? detail : "";
            this.targetPackage = targetPackage != null ? targetPackage : "";
            this.elements = elements != null ? elements : new ArrayList<>();
            this.capturedText = capturedText != null ? capturedText : "";
            this.segments = segments != null ? segments : new ArrayList<>();
            this.screenWidth = screenWidth;
            this.screenHeight = screenHeight;
            this.composerTopY = composerTopY;
            this.pendingOnly = pendingOnly;
            this.userPromptOnly = userPromptOnly;
        }

        public static ActionOutcome success(String detail, String targetPackage) {
            return new ActionOutcome(true, "SUCCESS", detail, targetPackage, null, "", null, 0, 0, 0, false, false);
        }

        public static ActionOutcome inspection(
            String detail,
            String targetPackage,
            List<UiElementInfo> elements
        ) {
            return new ActionOutcome(true, "SUCCESS", detail, targetPackage, elements, "", null, 0, 0, 0, false, false);
        }

        public static ActionOutcome capture(
            String detail,
            String targetPackage,
            String capturedText
        ) {
            return new ActionOutcome(true, "SUCCESS", detail, targetPackage, null, capturedText, null, 0, 0, 0, false, false);
        }

        public static ActionOutcome capture(
            String detail,
            String targetPackage,
            String capturedText,
            List<ChatGptResponseExtractor.ResponseSegment> segments,
            int screenWidth,
            int screenHeight,
            int composerTopY
        ) {
            return new ActionOutcome(
                true,
                "SUCCESS",
                detail,
                targetPackage,
                null,
                capturedText,
                segments,
                screenWidth,
                screenHeight,
                composerTopY,
                false,
                false
            );
        }

        public static ActionOutcome captureFailure(
            String code,
            String detail,
            String targetPackage,
            List<ChatGptResponseExtractor.ResponseSegment> segments,
            int screenWidth,
            int screenHeight,
            int composerTopY,
            boolean pendingOnly,
            boolean userPromptOnly
        ) {
            return new ActionOutcome(
                false,
                code,
                detail,
                targetPackage,
                null,
                "",
                segments,
                screenWidth,
                screenHeight,
                composerTopY,
                pendingOnly,
                userPromptOnly
            );
        }

        public static ActionOutcome error(String code, String detail, String targetPackage) {
            return new ActionOutcome(false, code, detail, targetPackage, null, "", null, 0, 0, 0, false, false);
        }
    }

    /** Cancels queued Accessibility operations belonging to the active workflow step. */
    default void cancelPendingOperations() {
    }

    /** Starts an isolated automation session for targetAlias, cancelling stale prior callbacks/overlays. */
    default void beginSession(String targetAlias) {
        cancelPendingOperations();
    }

    final class NotificationSignal {
        public final String packageName;
        public final String summary;
        public final long timestampMs;

        public NotificationSignal(String packageName, String summary, long timestampMs) {
            this.packageName = packageName != null ? packageName : "";
            this.summary = summary != null ? summary : "";
            this.timestampMs = timestampMs;
        }
    }

    /** Returns a recent sanitized download/status notification or toast signal for targetAlias if available. */
    default NotificationSignal getRecentTargetNotification(String targetAlias, long maxAgeMs) {
        return null;
    }

    /** Returns the most recently observed foreground package name tracked by Accessibility. */
    default String getObservedForegroundPackage() {
        return "";
    }

    /** Returns a monotonically increasing sequence bumped on window/content transitions. */
    default long getUiTransitionSequence() {
        return 0L;
    }

    /** Reusable action memory and optional device-side recovery capabilities. */
    default boolean supportsAdaptiveUiActions() { return false; }

    /** Native Flow driver exposes live orientation settings; legacy/headless drivers need not emulate them. */
    default boolean supportsFlowOutputQualityPolicy() { return false; }
    default String readVerifiedControl(String targetPackage, String action) { return ""; }
    default void rememberVerifiedControl(String targetPackage, String action, UiElementInfo control) {}
    default String chatGptDraftState(String expected) { return "UNKNOWN"; }
    default ActionOutcome dismissChatGptKeyboard(String expected) {
        return ActionOutcome.error("UNSUPPORTED_ON_API_LEVEL", "Keyboard recovery unavailable.", "com.openai.chatgpt");
    }
    default ActionOutcome findChatGptVisualSend(String expected) {
        return ActionOutcome.error("UNSUPPORTED_ON_API_LEVEL", "Visual recognition unavailable.", "com.openai.chatgpt");
    }

    /** Bounded foreground recovery for the same ChatGPT conversation after focus loss. */
    default ActionOutcome recoverChatGptForeground(long timeoutMs) {
        return ActionOutcome.error("UNSUPPORTED_ON_API_LEVEL", "Foreground recovery unavailable.", "");
    }

    default ActionOutcome findChatGptVisualBottom() {
        return ActionOutcome.error("UNSUPPORTED_ON_API_LEVEL", "Visual bottom recognition unavailable.", "com.openai.chatgpt");
    }

    /** Native workflow-only actions; production re-resolves the verified live editor/Send control. */
    default ActionOutcome setNativeMetaAiComposer(UiElementInfo composer, String expectedPrompt) {
        return setText(composer.viewId, composer.contentDesc,
            UiCheckHelper.resolveInputSelectorText(composer), expectedPrompt, "meta_ai");
    }

    default ActionOutcome dispatchNativeMetaAiSend(String expectedPrompt, UiElementInfo send) {
        return dispatchNativeMetaAiSend(expectedPrompt,send,false);
    }

    default ActionOutcome dispatchNativeMetaAiSend(String expectedPrompt, UiElementInfo send, boolean preferGesture) {
        if (preferGesture || (send.viewId.isEmpty() && send.contentDesc.isEmpty() && send.text.isEmpty()))
            return tapAt((send.left+send.right)/2f,(send.top+send.bottom)/2f,"meta_ai");
        return click(send.viewId,send.contentDesc,send.text,"meta_ai");
    }

    default ActionOutcome findMetaAiVisualSend(String expectedPrompt) {
        return ActionOutcome.error("ELEMENT_NOT_FOUND", "Visual Meta AI Send recognition unavailable.", "");
    }

    default ActionOutcome findMetaAiVisualImage(String expectedPrompt) {
        return ActionOutcome.error("ELEMENT_NOT_FOUND", "Visual image recognition unavailable.", "");
    }

    /** Called only after a full known prompt was verified and the same message collapsed. */
    default ActionOutcome findMetaAiVisualImageForVerifiedTurn(String expectedPrompt, UiElementInfo collapsedAnchor) {
        return findMetaAiVisualImage(expectedPrompt);
    }

    default ActionOutcome findMetaAiVisualClose() {
        return ActionOutcome.error("ELEMENT_NOT_FOUND", "Visual viewer close recognition unavailable.", "");
    }

    default ActionOutcome findMetaAiVisualDownload() {
        return ActionOutcome.error("ELEMENT_NOT_FOUND", "Visual download recognition unavailable.", "");
    }

    /**
     * Compares visible Photo Picker thumbnails against the verified source image using ephemeral
     * on-device visual matching (never saved or transmitted). Returns one unique matched element.
     */
    default ActionOutcome findFlowPickerVisualThumbnail(
        String expectedImagePath,
        String expectedImageSha256,
        int sceneNumber,
        String expectedDisplayName
    ) {
        return ActionOutcome.error("UNSUPPORTED_ON_API_LEVEL", "Visual picker matching unavailable.", "");
    }

    /**
     * Compares visible Photo Picker thumbnails using both the verified source image and an optional
     * published JPEG fallback reference (handles WebP-to-JPEG handoff, square cropping, and
     * screenshot-based single-thumbnail detection when accessibility labels/bounds are absent).
     */
    default ActionOutcome findFlowPickerVisualThumbnail(
        String expectedImagePath,
        String expectedImageSha256,
        String fallbackJpegRef,
        int sceneNumber,
        String expectedDisplayName
    ) {
        return findFlowPickerVisualThumbnail(expectedImagePath, expectedImageSha256, sceneNumber, expectedDisplayName);
    }

    /**
     * Verifies the currently attached media preview inside Google Flow composer visually matches
     * the expected scene image (returns MATCH, WRONG_IMAGE_MISMATCH, or UNVERIFIED).
     */
    default ActionOutcome verifyFlowAttachmentVisualMatch(
        String expectedImagePath,
        String expectedImageSha256
    ) {
        return ActionOutcome.error("UNSUPPORTED_ON_API_LEVEL", "Visual attachment verification unavailable.", "");
    }

    /**
     * Verifies the attached composer thumbnail visually using both the verified source image and
     * an optional published JPEG fallback reference (handles WebP->JPEG handoff & Compose crops).
     */
    default ActionOutcome verifyFlowAttachmentVisualMatch(
        String expectedImagePath,
        String expectedImageSha256,
        String fallbackJpegPath
    ) {
        return verifyFlowAttachmentVisualMatch(expectedImagePath, expectedImageSha256);
    }

    /**
     * Full composer visual identity check comparing against verified source image, fallback JPEG
     * (local file OR content:// MediaStore URI), and optional other project scene images so
     * VERIFIED_WRONG requires genuine contradictory identity evidence.
     */
    default ActionOutcome verifyFlowAttachmentVisualMatch(
        String expectedImagePath,
        String expectedImageSha256,
        String fallbackJpegRef,
        List<String> otherSceneImagePaths
    ) {
        return verifyFlowAttachmentVisualMatch(expectedImagePath, expectedImageSha256, fallbackJpegRef);
    }

    /**
     * When Collections root exposes unlabeled category cards (missing accessibility text), uses an
     * ephemeral in-memory screenshot + card/label-strip contrast heuristics to return ranked candidate
     * bounds for "From this device". Callers MUST verify the resulting screen after every tap.
     */
    /** True only for drivers with the native Flow screen/visual download navigation contract. */
    default boolean supportsFlowVisualDownloadNavigation() { return false; }

    /** Optional, on-device OCR of approved Flow navigation labels only. */
    default ActionOutcome inspectFlowNavigationVisual() {
        return ActionOutcome.error("UNSUPPORTED_ON_API_LEVEL", "Flow visual navigation unavailable.", "google_flow");
    }

    default ActionOutcome findFlowPickerFromThisDeviceVisual() {
        return ActionOutcome.error("UNSUPPORTED_ON_API_LEVEL", "Visual Collections card detection unavailable.", "file_picker");
    }

    /** Returns true if an Android soft-keyboard (TYPE_INPUT_METHOD) window is currently visible. */
    default boolean isKeyboardVisible() {
        return false;
    }

    /** Safely dismisses an open soft keyboard while inside Photo Picker without exiting the picker. */
    default ActionOutcome dismissPickerKeyboard() {
        return ActionOutcome.error("UNSUPPORTED_ON_API_LEVEL", "Keyboard dismiss unavailable.", "file_picker");
    }

    /** Safely dismisses an open soft keyboard inside targetAlias without exiting the active screen/project. */
    default ActionOutcome dismissTargetKeyboard(String targetAlias) {
        return ActionOutcome.error("UNSUPPORTED_ON_API_LEVEL", "Keyboard dismiss unavailable.", targetAlias);
    }

    /**
     * Focuses the target editable field, copies exact inputText to ClipboardManager, clears any partial
     * leftover content to avoid duplication, pastes via AccessibilityNodeInfo.ACTION_PASTE, and verifies
     * the complete text against inputText.
     */
    default ActionOutcome focusAndPasteText(
        String viewId,
        String contentDesc,
        String text,
        String inputText,
        String targetAlias
    ) {
        return ActionOutcome.error("UNSUPPORTED_ON_API_LEVEL", "Clipboard paste fallback unavailable.", targetAlias);
    }

    /** Performs IME Search / Enter on the currently focused editable search field if supported. */
    default ActionOutcome submitSearchAction(String targetAlias) {
        return ActionOutcome.error("UNSUPPORTED_ON_API_LEVEL", "IME search submit unavailable.", targetAlias);
    }

    /**
     * Probes at runtime whether Google Flow declares an ACTION_SEND image receiver; launches it ONLY
     * if declared. Never fakes success or bypasses Android security. Returns detail="UNSUPPORTED_NOT_DECLARED"
     * when Google Flow does not expose a share-intent receiver.
     */
    default ActionOutcome tryLaunchFlowShareIntent(String contentUriString, String mimeType) {
        return ActionOutcome.error("UNSUPPORTED_NOT_DECLARED", "Direct Flow share intent unavailable.", "");
    }

    boolean isAccessibilityRegistered();

    boolean isAccessibilityConnected();

    boolean launchApp(String targetAlias);

    boolean launchUrl(String url, String targetAlias);

    ActionOutcome waitForForeground(String targetAlias, long timeoutMs);

    ActionOutcome inspectScreen(String targetAlias);

    ActionOutcome setText(
        String viewId,
        String contentDesc,
        String text,
        String inputText,
        String targetAlias
    );

    ActionOutcome click(
        String viewId,
        String contentDesc,
        String text,
        String targetAlias
    );

    ActionOutcome scroll(String direction, String targetAlias);

    /** Short backward gesture within the native Meta AI message viewport. */
    default ActionOutcome scrollMetaAiToPreviousMessage(UiElementInfo reply) {
        return scroll("backward", "meta_ai");
    }

    /** Scroll backward specifically inside the verified conversation_history_list container when available. */
    default ActionOutcome scrollMetaAiContainerBackward(UiElementInfo container, UiElementInfo reply) {
        return scrollMetaAiToPreviousMessage(reply);
    }

    /** Short forward gesture with overlap inside the verified chat history. */
    default ActionOutcome scrollMetaAiContainerForward(UiElementInfo container, UiElementInfo reply) {
        return ActionOutcome.error("META_AI_FORWARD_SCROLL_UNSUPPORTED","Verified container scroll unavailable.","meta_ai");
    }

    ActionOutcome swipe(String direction, String targetAlias);

    ActionOutcome goBack(String targetAlias);

    ActionOutcome tapAt(float x, float y, String targetAlias);

    ActionOutcome captureVisibleResponse(String targetAlias);

    String getVerifiedPackage(String targetAlias);
}
