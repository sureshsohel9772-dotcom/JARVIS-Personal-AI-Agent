package com.jarvis.ai;

import com.jarvis.ai.AutomationDriver.UiElementInfo;
import java.util.List;
import org.json.JSONObject;

/** Reusable persisted selector signature. Never persist screen coordinates or draft content. */
final class UiActionMemory {
    private UiActionMemory() {}

    static String encode(UiElementInfo control) {
        if (control == null || control.editable) return "";
        try {
            JSONObject json = new JSONObject();
            json.put("id", control.viewId);
            json.put("desc", control.contentDesc);
            json.put("text", control.text);
            json.put("class", control.className);
            return json.toString();
        } catch (Exception e) { return ""; }
    }

    static UiElementInfo find(String saved, List<UiElementInfo> live) {
        if (saved == null || saved.isEmpty() || live == null) return null;
        try {
            JSONObject json = new JSONObject(saved);
            String id = json.optString("id"), desc = json.optString("desc"),
                text = json.optString("text"), cls = json.optString("class");
            UiElementInfo match = null;
            for (UiElementInfo node : live) {
                if (node == null || !node.enabled || node.editable || node.scrollable
                    || !cls.equals(node.className)) continue;
                // A generic/empty ID is not evidence. Use the complete recorded label;
                // a missing label can use only a non-generic matching resource ID.
                boolean sameLabel = (!desc.isEmpty() && desc.equalsIgnoreCase(node.contentDesc))
                    || (!text.isEmpty() && text.equalsIgnoreCase(node.text));
                String label = (!desc.isEmpty() ? desc : text).toLowerCase(java.util.Locale.ROOT);
                String token = label.split("[^a-z0-9]+", 2)[0];
                boolean stableId = token.length() >= 3 && id.contains(":id/")
                    && id.substring(id.lastIndexOf('/')+1).toLowerCase(java.util.Locale.ROOT).contains(token)
                    && id.equals(node.viewId)
                    && node.contentDesc.isEmpty() && node.text.isEmpty();
                if (!sameLabel && !stableId) continue;
                if (!ChatGptSendController.hasBounds(node)) continue;
                if (match != null && !ChatGptSendController.sameControl(match, node)) return null;
                if (match == null || node.clickable) match = node;
            }
            return match;
        } catch (Exception e) { return null; }
    }
}
