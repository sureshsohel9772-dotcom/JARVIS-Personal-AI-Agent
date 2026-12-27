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

    /** A Reply field identifies a conversation, unlike the empty Ask Meta AI home.
     * Recover an offscreen sent bubble only while remaining in this chat. */
    static boolean canSeekPreviousPrompt(List<UiElementInfo> nodes, List<String> prompts) {
        UiElementInfo reply = chatComposer(nodes);
        if (!hasBounds(reply) || !reply.editable || isViewer(nodes)
            || latestScenePrompt(nodes, prompts) != null) return false;
        String identity = (reply.hintText + " " + reply.contentDesc + " " + reply.viewId)
            .toLowerCase(Locale.ROOT);
        String value = reply.text.trim();
        boolean replyPlaceholder = value.equalsIgnoreCase("Reply")
            || value.equalsIgnoreCase("Reply...") || value.equalsIgnoreCase("Reply…");
        return (identity.contains("reply") || replyPlaceholder)
            && (value.isEmpty() || replyPlaceholder || value.equalsIgnoreCase(reply.hintText.trim()));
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


    private static String promptText(UiElementInfo node) {
        return normalized(node.text.isEmpty() ? node.contentDesc : node.text);
    }

    static boolean isCollapsedPrompt(UiElementInfo node) {
        if (node == null) return false;
        String text = promptText(node);
        return text.endsWith("...") || text.endsWith("…");
    }

    /** Find the latest visible scene message (including an ambiguous collapsed prefix).
     * A shared prefix is an invitation to expand, never proof that the scene was sent. */
    static UiElementInfo latestScenePrompt(List<UiElementInfo> nodes, List<String> prompts) {
        if (nodes == null || prompts == null) return null;
        UiElementInfo composer = chatComposer(nodes);
        if (!hasBounds(composer)) return null;
        UiElementInfo latest = null;
        for (UiElementInfo node : nodes) {
            if (!hasBounds(node) || !node.enabled || node.editable || node.scrollable
                || node.bottom > composer.top) continue;
            String value = visiblePrefix(promptText(node));
            if (value.length() < 18) continue;
            boolean matches = false;
            for (String prompt : prompts) {
                String expected = normalized(prompt);
                if (expected.equals(value) || (value.length() >= 40 && expected.startsWith(value))) {
                    matches = true;
                    break;
                }
            }
            if (matches && (latest == null || node.bottom > latest.bottom
                || (node.bottom == latest.bottom && promptText(node).length() > promptText(latest).length()))) {
                latest = node;
            }
        }
        return latest;
    }

    static UiElementInfo collapsedCurrentCandidate(List<UiElementInfo> nodes, List<String> prompts, int index) {
        if (prompts == null || index < 0 || index >= prompts.size()) return null;
        UiElementInfo latest = latestScenePrompt(nodes, prompts);
        if (!isCollapsedPrompt(latest)) return null;
        String prefix = visiblePrefix(promptText(latest));
        return prefix.length() >= 40 && normalized(prompts.get(index)).startsWith(prefix) ? latest : null;
    }

    static UiElementInfo exactCurrentPromptAnchor(List<UiElementInfo> nodes, List<String> prompts, int index) {
        UiElementInfo anchor = uniquePromptAnchor(nodes, prompts, index, Integer.MAX_VALUE);
        if (anchor == null || isCollapsedPrompt(anchor)) return null;
        return normalized(prompts.get(index)).equals(promptText(anchor)) ? anchor : null;
    }

    /** A collapsed message can only be reused as an identity in the same uninterrupted
     * expand/verify/collapse transaction, with the same text and position. */
    static boolean sameCollapsedPrompt(UiElementInfo before, UiElementInfo after) {
        return hasBounds(before) && hasBounds(after) && isCollapsedPrompt(before) && isCollapsedPrompt(after)
            && promptText(before).equals(promptText(after))
            && Math.abs(before.left - after.left) <= 48 && Math.abs(before.right - after.right) <= 48
            && Math.abs(before.top - after.top) <= 64;
    }

    /** Aim at the chevron inside the message, not at any composer or Send control.
     * Prefer an explicit expand/collapse accessibility control, then a bounded bubble tap. */
    static float[] promptTogglePoint(List<UiElementInfo> nodes, UiElementInfo anchor, boolean expanding) {
        UiElementInfo composer = chatComposer(nodes);
        if (!hasBounds(anchor) || !hasBounds(composer) || anchor.editable || anchor.bottom > composer.top) return null;
        UiElementInfo bubble = anchor;
        for (UiElementInfo e : nodes) {
            if (!hasBounds(e) || !e.enabled || e.editable || e.scrollable || !e.clickable) continue;
            if (e.left <= anchor.left && e.right >= anchor.right && e.top <= anchor.top && e.bottom >= anchor.bottom
                && e.bottom <= composer.top && anchor.top-e.top <= 80 && e.bottom-anchor.bottom <= 80
                && anchor.left-e.left <= 100 && e.right-anchor.right <= 140
                && (bubble == anchor || (long)(e.right-e.left)*(e.bottom-e.top)
                    < (long)(bubble.right-bubble.left)*(bubble.bottom-bubble.top))) bubble = e;
        }
        for (UiElementInfo e : nodes) {
            if (!hasBounds(e) || !e.enabled || e.editable || e.scrollable || e.bottom > composer.top) continue;
            String action = (e.text+" "+e.contentDesc+" "+e.viewId).trim().toLowerCase(Locale.ROOT);
            boolean named = expanding ? action.contains("expand") || action.contains("show more")
                || action.contains("read more") || action.contains("see more")
                : action.contains("collapse") || action.contains("show less") || action.contains("read less");
            if (named && e.left >= bubble.right-180 && e.right <= bubble.right+80
                && e.top >= bubble.top-40 && e.bottom <= bubble.top+180
                && e.right-e.left <= 180 && e.bottom-e.top <= 180) {
                return new float[]{(e.left+e.right)/2f,(e.top+e.bottom)/2f};
            }
        }
        int width=bubble.right-bubble.left, height=bubble.bottom-bubble.top;
        if (width < 180 || height < 35) return null;
        return new float[]{bubble.right-Math.min(64f,width*.08f),
            bubble.top+Math.min(60f,height*.22f)};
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
