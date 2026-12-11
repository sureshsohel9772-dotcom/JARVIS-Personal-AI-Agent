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
        public final boolean enabled;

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
            this(viewId, className, contentDesc, text, "", clickable, editable, scrollable, enabled);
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
            this.viewId = viewId != null ? viewId : "";
            this.className = className != null ? className : "";
            this.contentDesc = contentDesc != null ? contentDesc : "";
            this.text = text != null ? text : "";
            this.hintText = hintText != null ? hintText : "";
            this.clickable = clickable;
            this.editable = editable;
            this.scrollable = scrollable;
            this.enabled = enabled;
        }
    }

    final class ActionOutcome {
        public final boolean ok;
        public final String code;
        public final String detail;
        public final String targetPackage;
        public final List<UiElementInfo> elements;
        public final String capturedText;

        private ActionOutcome(
            boolean ok,
            String code,
            String detail,
            String targetPackage,
            List<UiElementInfo> elements,
            String capturedText
        ) {
            this.ok = ok;
            this.code = code != null ? code : "";
            this.detail = detail != null ? detail : "";
            this.targetPackage = targetPackage != null ? targetPackage : "";
            this.elements = elements != null ? elements : new ArrayList<>();
            this.capturedText = capturedText != null ? capturedText : "";
        }

        public static ActionOutcome success(String detail, String targetPackage) {
            return new ActionOutcome(true, "SUCCESS", detail, targetPackage, null, "");
        }

        public static ActionOutcome inspection(
            String detail,
            String targetPackage,
            List<UiElementInfo> elements
        ) {
            return new ActionOutcome(true, "SUCCESS", detail, targetPackage, elements, "");
        }

        public static ActionOutcome capture(
            String detail,
            String targetPackage,
            String capturedText
        ) {
            return new ActionOutcome(true, "SUCCESS", detail, targetPackage, null, capturedText);
        }

        public static ActionOutcome error(String code, String detail, String targetPackage) {
            return new ActionOutcome(false, code, detail, targetPackage, null, "");
        }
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

    ActionOutcome captureVisibleResponse(String targetAlias);

    String getVerifiedPackage(String targetAlias);
}
