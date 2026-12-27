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

    /** Native Meta AI may expose stale editable nodes above the real bottom Reply composer.
     * Use field identity, not the input's draft text, to locate that composer. */
    static UiElementInfo chatComposer(List<UiElementInfo> nodes) {
        if (nodes == null || isViewer(nodes)) return null;
        UiElementInfo best = null;
        for (UiElementInfo e : nodes) {
            if (!hasBounds(e) || !e.enabled || !e.editable) continue;
            String identity = (e.hintText + " " + e.contentDesc + " " + e.viewId)
                .trim().toLowerCase(Locale.ROOT);
            String value = e.text.trim().toLowerCase(Locale.ROOT);
            boolean named = identity.contains("reply") || identity.contains("ask meta ai")
                || identity.contains("message meta ai") || identity.contains("composer")
                || value.equals("reply...") || value.equals("reply…") || value.equals("reply");
            if (named && (best == null || e.top > best.top)) best = e;
        }
        if (best != null) return best;
        return UiCheckHelper.findPromptInputField(nodes);
    }

    private static String normalized(String text) {
        return text == null ? "" : text.trim().replaceAll("\\s+", " ");
    }

    private static String visiblePrefix(String text) {
        String visible = normalized(text);
        if (visible.endsWith("...")) visible = visible.substring(0, visible.length()-3).trim();
        else if (visible.endsWith("…")) visible = visible.substring(0, visible.length()-1).trim();
        return visible;
    }

    /** The latest scene-prompt bubble must match this scene uniquely. A shared prefix,
     * or a later bubble for a different scene, cannot authorize a download. */
    static UiElementInfo uniquePromptAnchor(List<UiElementInfo> nodes, List<String> prompts,
                                            int index, int beforeY) {
        if (nodes == null || prompts == null || index < 0 || index >= prompts.size()) return null;
        UiElementInfo composer = chatComposer(nodes);
        int bottomLimit = composer != null && hasBounds(composer)
            ? Math.min(beforeY, composer.top) : beforeY;
        UiElementInfo latest = null;
        int latestIndex = -1;
        for (UiElementInfo e : nodes) {
            if (!hasBounds(e) || !e.enabled || e.editable || e.bottom > bottomLimit) continue;
            String prefix = visiblePrefix(e.text);
            if (prefix.isEmpty()) prefix = visiblePrefix(e.contentDesc);
            if (prefix.length() < 18) continue;
            int count = 0, matched = -1;
            for (int i = 0; i < prompts.size(); i++) {
                String expected = normalized(prompts.get(i));
                if (expected.equals(prefix) || (prefix.length() >= 40 && expected.startsWith(prefix))) {
                    count++;
                    matched = i;
                }
            }
            if (count == 0) continue;
            int candidate = count == 1 ? matched : -1;
            if (latest == null || e.bottom > latest.bottom) {
                latest = e;
                latestIndex = candidate;
            } else if (e.bottom == latest.bottom && candidate != latestIndex) {
                latestIndex = -1;
            }
        }
        return latestIndex == index ? latest : null;
    }

    static UiElementInfo currentSceneCard(List<UiElementInfo> nodes, List<String> prompts, int index) {
        UiElementInfo card = imageCard(nodes);
        if (card == null) return null;
        // Check all visible bubbles, including ones BELOW the card. Never select a
        // previous image just because the matching new prompt is still generating.
        UiElementInfo latest = uniquePromptAnchor(nodes, prompts, index, Integer.MAX_VALUE);
        return latest != null && latest.bottom <= card.top ? card : null;
    }
    static UiElementInfo promptAnchor(List<UiElementInfo> nodes, String expected) {
        if (expected == null || expected.length() < 18) return null;
        return uniquePromptAnchor(nodes, java.util.Collections.singletonList(expected), 0, Integer.MAX_VALUE);
    }
    static UiElementInfo imageCard(List<UiElementInfo> nodes) {
        if (nodes == null || isViewer(nodes)) return null;
        UiElementInfo best = null;
        UiElementInfo composer = chatComposer(nodes);
        int width = 0, composerTop = hasBounds(composer) ? composer.top : Integer.MAX_VALUE;
        for (UiElementInfo e : nodes) if (hasBounds(e)) {
            width = Math.max(width, e.right);
        }
        for (UiElementInfo e : nodes) {
            if (!hasBounds(e) || !e.enabled || e.editable || e.scrollable) continue;
            String id = label(e), cls = e.className.toLowerCase(Locale.ROOT);
            if (id.contains("avatar") || id.contains("profile") || id.contains("logo")
                || id.contains("attachment") || id.contains("upload") || id.contains("send")
                || id.contains("prompt") || id.contains("share")) continue;
            int w = e.right - e.left, h = e.bottom - e.top;
            if (w < Math.max(180, width * .55) || h < 150 || (long)w*h < 60000
                || e.bottom > composerTop || w < h * 0.65 || w > h * 2.50) continue;
            boolean identified = cls.contains("image") || id.contains("generated image")
                || id.contains("generated photo") || id.contains("image preview") || id.contains("image result");
            boolean unlabeledCard = e.clickable && e.text.trim().isEmpty()
                && e.contentDesc.trim().isEmpty() && cls.endsWith("view");
            if (!identified && (!unlabeledCard || w < h * 1.35 || w > h * 2.25)) continue;
            // Latest fully visible wide card, not an avatar or a full-page container.
            if (best == null || e.bottom > best.bottom
                || (e.bottom == best.bottom && w > best.right - best.left)) best = e;
        }
        return best;
    }
}
