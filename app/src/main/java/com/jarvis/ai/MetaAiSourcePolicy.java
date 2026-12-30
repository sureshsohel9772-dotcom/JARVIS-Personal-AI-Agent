package com.jarvis.ai;

import java.util.List;
import java.util.Locale;
import org.json.JSONObject;

/** Explicit user-selected source; never rotate accounts or retry a quota refusal. */
final class MetaAiSourcePolicy {
    static final String SOURCE_KEY = "metaAiImageSource";
    static final String MODE_KEY = "whatsappCloneMode";
    static final String MODE_AUTO = "AUTO";
    static final String AUTO_FALLBACK_KEY = "metaAiAutomaticWhatsAppFallback";
    static final String MODE_MANUAL = "MANUAL";
    static final String WHATSAPP_CLONE = "WHATSAPP_CLONE_HANDOFF";
    static final String LIMIT_REASON = "META_AI_LIMIT_REACHED";
    static final String CLONE_WAIT_REASON = "WHATSAPP_CLONE_IMAGE_REQUIRED";
    static final String CLONE_AUTO_WAIT_REASON = "WHATSAPP_CLONE_AUTO_ACTIVE";
    static final String LIMIT_HINT = "Meta AI की limit खत्म है। Limit reset होने तक रुकें, या अगर आपके WhatsApp Meta AI में image सुविधा उपलब्ध है तो Clone mode चुनें।";

    private MetaAiSourcePolicy() {}

    static boolean isAutomaticFallbackAuthorized(JSONObject artifacts) {
        return artifacts != null && !isClone(artifacts) && artifacts.optBoolean(AUTO_FALLBACK_KEY, false);
    }

    static boolean isClone(JSONObject artifacts) {
        return artifacts != null && WHATSAPP_CLONE.equals(artifacts.optString(SOURCE_KEY, ""));
    }

    static boolean isCloneAuto(JSONObject artifacts) {
        return isClone(artifacts) && MODE_AUTO.equalsIgnoreCase(artifacts.optString(MODE_KEY, "").trim());
    }

    static boolean isCloneManual(JSONObject artifacts) {
        return isClone(artifacts) && !isCloneAuto(artifacts);
    }

    static boolean isQuotaExhausted(List<AutomationDriver.UiElementInfo> elements) {
        if (elements == null) return false;
        // Match quota-specific UI copy, not a generic error or the user's editable prompt.
        for (AutomationDriver.UiElementInfo element : elements) {
            if (element == null || element.editable) continue;
            if (isQuotaMessage(element.text) || isQuotaMessage(element.contentDesc)) return true;
        }
        return false;
    }

    static boolean isQuotaMessage(String input) {
        if (input == null) return false;
        String s = input.toLowerCase(Locale.ROOT).replaceAll("\\s+", " ").trim();
        return s.contains("upgrade to create more images")
            || (s.contains("you reached your limit") && (s.contains("media with ai") || s.contains("wait until tomorrow")))
            || (s.contains("media generation") && s.contains("limit")
                && (s.contains("खत्म") || s.contains("reached") || s.contains("exhausted")))
            || s.contains("image generation limit reached")
            || s.contains("you've reached your image generation limit")
            || s.contains("you have reached your image generation limit")
            || s.contains("you've reached your media generation limit");
    }
}
