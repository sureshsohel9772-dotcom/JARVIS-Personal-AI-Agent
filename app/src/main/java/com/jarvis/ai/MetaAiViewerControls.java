package com.jarvis.ai;

import java.util.List;
import java.util.Locale;
import com.jarvis.ai.AutomationDriver.UiElementInfo;

/** Conservative recognition of the Meta AI native image viewer and generated cards. */
final class MetaAiViewerControls {
    private MetaAiViewerControls() {}
    static String label(UiElementInfo e) {
        return (e.text + " " + e.contentDesc + " " + e.hintText + " " + e.viewId)
            .trim().toLowerCase(Locale.ROOT);
    }
    static boolean hasBounds(UiElementInfo e) {
        return e != null && e.right > e.left && e.bottom > e.top && e.left >= 0 && e.top >= 0;
    }
    static UiElementInfo shareAnchor(List<UiElementInfo> nodes) {
        if (nodes == null) return null;
        UiElementInfo best = null;
        int screenWidth = 0;
        int screenHeight = 0;
        for (UiElementInfo e : nodes) if (hasBounds(e)) {
            screenWidth = Math.max(screenWidth, e.right);
            screenHeight = Math.max(screenHeight, e.bottom);
        }
        if (screenWidth < 200 || screenHeight < 400) return null;
        for (UiElementInfo e : nodes) {
            if (!hasBounds(e) || !e.enabled || e.editable) continue;
            if (!("share".equalsIgnoreCase(e.text.trim()) || "share".equalsIgnoreCase(e.contentDesc.trim()))) continue;
            if (e.left < screenWidth * .65 || e.bottom > screenHeight * .22) continue;
            if (best == null || e.right - e.left > best.right - best.left) best = e;
        }
        return best;
    }
    static boolean hasImageEditComposer(List<UiElementInfo> nodes) {
        if (nodes == null) return false;
        for (UiElementInfo e : nodes) if (e != null && (label(e).contains("describe your changes")
            || label(e).contains("describe changes"))) return true;
        return false;
    }
    static boolean isViewer(List<UiElementInfo> nodes) {
        if (hasImageEditComposer(nodes)) return true;
        UiElementInfo share = shareAnchor(nodes);
        if (share == null) return false;
        for (UiElementInfo e : nodes) {
            if (e == null) continue;
            String id = label(e);
            if (id.contains("describe your changes") || id.contains("describe changes")
                || id.contains("straighten underline") || id.contains("refine arrows")) return true;
            if (hasBounds(e) && e.left < share.left / 3 && Math.abs(e.top - share.top) < share.bottom - share.top
                && ("close".equalsIgnoreCase(e.text.trim()) || "close".equalsIgnoreCase(e.contentDesc.trim()))) return true;
        }
        return false;
    }
    static UiElementInfo promptAnchor(List<UiElementInfo> nodes, String expected) {
        if (nodes == null || expected == null || expected.length() < 40) return null;
        UiElementInfo latest = null;
        for (UiElementInfo e : nodes) {
            if (!hasBounds(e) || e.editable) continue;
            String text = e.text.trim();
            if (text.endsWith("...")) text = text.substring(0,text.length()-3).trim();
            if (text.endsWith("…")) text = text.substring(0,text.length()-1).trim();
            if (text.length() >= 40 && expected.startsWith(text)
                && (latest == null || e.bottom > latest.bottom)) latest = e;
        }
        return latest;
    }
    static UiElementInfo imageCard(List<UiElementInfo> nodes) {
        if (nodes == null || isViewer(nodes)) return null;
        UiElementInfo best = null;
        int width = 0, composerTop = Integer.MAX_VALUE;
        for (UiElementInfo e : nodes) if (hasBounds(e)) {
            width = Math.max(width, e.right);
            if (e.editable) composerTop = Math.min(composerTop, e.top);
        }
        for (UiElementInfo e : nodes) {
            if (!hasBounds(e) || !e.enabled || e.editable || e.scrollable) continue;
            String id = label(e), cls = e.className.toLowerCase(Locale.ROOT);
            if (id.contains("avatar") || id.contains("profile") || id.contains("logo")
                || id.contains("attachment") || id.contains("upload") || id.contains("send")
                || id.contains("prompt") || id.contains("share")) continue;
            int w = e.right - e.left, h = e.bottom - e.top;
            if (w < Math.max(180, width * .55) || h < 150 || (long)w*h < 60000
                || e.bottom > composerTop || w < h * 1.35 || w > h * 2.25) continue;
            boolean identified = cls.contains("image") || id.contains("generated image")
                || id.contains("generated photo") || id.contains("image preview") || id.contains("image result");
            boolean unlabeledCard = e.clickable && e.text.trim().isEmpty()
                && e.contentDesc.trim().isEmpty() && cls.endsWith("view");
            if (!identified && !unlabeledCard) continue;
            // Latest fully visible wide card, not an avatar or a full-page container.
            if (best == null || e.bottom > best.bottom
                || (e.bottom == best.bottom && w > best.right - best.left)) best = e;
        }
        return best;
    }
}
