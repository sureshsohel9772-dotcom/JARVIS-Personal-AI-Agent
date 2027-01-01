package com.jarvis.ai;

import java.util.List;
import java.util.Locale;
import com.jarvis.ai.AutomationDriver.UiElementInfo;

/** Conservative recognition of the Meta AI native image viewer and generated cards. */
final class MetaAiViewerControls {
    private MetaAiViewerControls() {}
    // Native prompt entry / Send and pre-tap image search use independent bounded, thread-local memos.
    // Cache text-derived values, never a UI node, match verdict, or foreground proof.
    private static final ThreadLocal<PreSendPromptScan> PRE_SEND_SCAN = new ThreadLocal<>();

    static final class PreSendPromptScan implements AutoCloseable {
        private static final int MAX_ENTRIES = 1024;
        private final java.util.Map<String, MetaAiMessageReadback.PreparedExpected> values = new java.util.HashMap<>();
        private PreSendPromptScan previous;
        private boolean active;

        void start() {
            if (active) return;
            previous = PRE_SEND_SCAN.get();
            PRE_SEND_SCAN.set(this);
            active = true;
        }

        MetaAiMessageReadback.PreparedExpected prepare(String text) {
            MetaAiMessageReadback.PreparedExpected value = values.get(text);
            if (value == null) {
                value = new MetaAiMessageReadback.PreparedExpected(text);
                if (active && values.size() < MAX_ENTRIES && (text == null || text.length() <= 32768)) values.put(text, value);
            }
            return value;
        }

        @Override public void close() {
            if (!active) return;
            values.clear();
            if (previous == null) PRE_SEND_SCAN.remove();
            else PRE_SEND_SCAN.set(previous);
            previous = null;
            active = false;
        }
    }

    static String label(UiElementInfo e) {
        return (e.text + " " + e.contentDesc + " " + e.hintText + " " + e.viewId)
            .trim().toLowerCase(Locale.ROOT);
    }
    static boolean hasBounds(UiElementInfo e) {
        return e != null && e.right > e.left && e.bottom > e.top && e.left >= 0 && e.top >= 0;
    }

    /** Locate the scrollable Meta AI conversation_history_list container if exposed. */
    static UiElementInfo findConversationHistoryList(List<UiElementInfo> nodes) {
        if (nodes == null) return null;
        UiElementInfo best = null;
        for (UiElementInfo e : nodes) {
            if (!hasBounds(e) || !e.enabled || !e.scrollable) continue;
            String id = e.viewId.toLowerCase(Locale.ROOT);
            if (id.contains("conversation_history_list") || id.endsWith(":id/conversation_history_list")) {
                if (best == null || (long)(e.right - e.left) * (e.bottom - e.top)
                    > (long)(best.right - best.left) * (best.bottom - best.top)) {
                    best = e;
                }
            }
        }
        return best;
    }

    /** Recognize an explicit "Collapse prompt" control proving the outgoing prompt is already expanded. */
    static UiElementInfo findCollapsePromptControl(List<UiElementInfo> nodes) {
        if (nodes == null) return null;
        UiElementInfo composer = chatComposer(nodes);
        int limitY = hasBounds(composer) ? composer.top : Integer.MAX_VALUE;
        for (UiElementInfo e : nodes) {
            if (!hasBounds(e) || !e.enabled || e.editable || e.scrollable || e.top >= limitY) continue;
            if (isCollapsePromptLabel(e)) return e;
        }
        return null;
    }

    static boolean isCollapsePromptLabel(UiElementInfo e) {
        if (e == null) return false;
        String action = (e.text + " " + e.contentDesc + " " + e.viewId).trim().toLowerCase(Locale.ROOT);
        return action.contains("collapse prompt")
            || action.equals("collapse")
            || action.contains("show less")
            || action.contains("read less")
            || action.contains("chevron_up")
            || action.contains("chevron up");
    }

    static boolean isPromptAlreadyExpanded(List<UiElementInfo> nodes, UiElementInfo anchor) {
        if (nodes == null || !hasBounds(anchor)) return false;
        for (UiElementInfo e : nodes) {
            if (!hasBounds(e) || !e.enabled || e.editable || !isCollapsePromptLabel(e)) continue;
            // Same turn region: button sits directly above, aligned with, or beside the expanded prompt.
            if (e.bottom >= anchor.top - 160 && e.top <= anchor.bottom + 120) {
                return true;
            }
        }
        return false;
    }

    /** True when the UI preview string was truncated to 60 chars + "..." by sanitizePreview()
     * even though raw AccessibilityNodeInfo readback contains > 60 characters without ellipsis. */
    static boolean isDisplayTruncated(UiElementInfo node) {
        if (node == null || node.metaAiMessageReadback == null) return false;
        String desc = node.contentDesc == null ? "" : node.contentDesc.trim();
        String txt = node.text == null ? "" : node.text.trim();
        boolean descCut = desc.endsWith("...") && desc.length() >= 60
            && node.metaAiMessageReadback.hasDescription()
            && node.metaAiMessageReadback.descriptionLength() > 60
            && !node.metaAiMessageReadback.hasDescriptionEllipsis();
        boolean textCut = txt.endsWith("...") && txt.length() >= 60
            && node.metaAiMessageReadback.hasText()
            && node.metaAiMessageReadback.textLength() > 60
            && !node.metaAiMessageReadback.hasTextEllipsis();
        return descCut || textCut;
    }

    static boolean isResponseMediaLabelOrId(UiElementInfo e) {
        if (e == null) return false;
        String viewId = e.viewId.toLowerCase(Locale.ROOT);
        String desc = e.contentDesc.trim().toLowerCase(Locale.ROOT);
        String txt = e.text.trim().toLowerCase(Locale.ROOT);
        String cls = e.className.toLowerCase(Locale.ROOT);
        if (viewId.contains("avatar") || viewId.contains("profile") || viewId.contains("logo")
            || desc.contains("avatar") || desc.contains("profile") || desc.contains("logo")
            || desc.contains("collapse prompt") || desc.contains("expand prompt")) {
            return false;
        }
        if (viewId.contains("conversation_media_item_")) return true;
        if (desc.matches("^image\\s+\\d+$") || txt.matches("^image\\s+\\d+$")) return true;
        String combined = label(e);
        return cls.contains("image")
            || combined.contains("generated image")
            || combined.contains("generated photo")
            || combined.contains("image preview")
            || combined.contains("image result");
    }

    static int countResponseMediaNodes(List<UiElementInfo> nodes) {
        if (nodes == null) return 0;
        int count = 0;
        for (UiElementInfo e : nodes) {
            if (hasBounds(e) && e.enabled && !e.editable && !e.scrollable && isResponseMediaLabelOrId(e)) {
                count++;
            }
        }
        return count;
    }

    /** Deterministic conversation identity fingerprint built from package, non-volatile header
     * title above the history list, scrollable container ID, and composer field identity. */
    static String conversationIdentity(List<UiElementInfo> nodes, String targetPackage) {
        String pkg = targetPackage == null ? "" : targetPackage.trim();
        if (nodes == null || nodes.isEmpty()) return "pkg=" + pkg + "|empty";
        UiElementInfo history = findConversationHistoryList(nodes);
        UiElementInfo composer = chatComposer(nodes);
        int headerLimit = hasBounds(history) ? history.top + 8
            : (hasBounds(composer) ? Math.min(260, Math.max(120, composer.top / 6)) : 260);
        String headerTitle = "";
        int bestHeaderLen = 0;
        for (UiElementInfo e : nodes) {
            if (!hasBounds(e) || !e.enabled || e.editable || e.scrollable) continue;
            if (e.bottom > headerLimit + 100 || e.top > headerLimit) continue;
            String id = e.viewId.toLowerCase(Locale.ROOT);
            if (id.contains("back") || id.contains("close") || id.contains("menu")
                || id.contains("more") || id.contains("avatar") || id.contains("profile")
                || id.contains("share") || id.contains("download")) continue;
            String candidate = normalized(!e.text.trim().isEmpty() ? e.text : e.contentDesc);
            if (candidate.isEmpty() || candidate.length() < 3) continue;
            String low = candidate.toLowerCase(Locale.ROOT);
            if (low.equals("back") || low.equals("menu") || low.equals("more")
                || low.equals("more options") || low.equals("new chat")
                || low.equals("collapse prompt") || low.equals("expand prompt")
                || low.matches("^\\d{1,2}:\\d{2}.*")) continue;
            if (candidate.length() > bestHeaderLen) {
                bestHeaderLen = candidate.length();
                headerTitle = candidate;
            }
        }
        String listId = history != null ? history.viewId : "";
        String composerKey = composer != null
            ? (normalized(composer.viewId) + "#" + normalized(composer.hintText) + "#" + normalized(composer.contentDesc))
            : "";
        // Avoid raw long text; normalize and keep stable compact identity.
        if (headerTitle.length() > 64) headerTitle = headerTitle.substring(0, 64);
        return "pkg=" + pkg
            + "|header=" + headerTitle.toLowerCase(Locale.ROOT)
            + "|list=" + listId.toLowerCase(Locale.ROOT)
            + "|composer=" + composerKey.toLowerCase(Locale.ROOT);
    }

    static boolean sameConversation(String baseline, String current) {
        if (baseline == null || current == null || baseline.isEmpty() || current.isEmpty()) return false;
        String bPkg = extractIdentityField(baseline, "pkg=");
        String cPkg = extractIdentityField(current, "pkg=");
        if (bPkg.isEmpty() || !bPkg.equals(cPkg)) return false;
        String bHeader = extractIdentityField(baseline, "header=");
        String cHeader = extractIdentityField(current, "header=");
        if (!bHeader.isEmpty() && !cHeader.isEmpty() && !bHeader.equals(cHeader)) return false;
        String bList = extractIdentityField(baseline, "list=");
        String cList = extractIdentityField(current, "list=");
        if (!bList.isEmpty() && !cList.isEmpty() && !bList.equals(cList)) return false;
        String bComposer = extractIdentityField(baseline, "composer=");
        String cComposer = extractIdentityField(current, "composer=");
        if (!bComposer.isEmpty() && !cComposer.isEmpty() && !bComposer.equals(cComposer)) return false;
        return true;
    }

    private static String extractIdentityField(String identity, String key) {
        int start = identity.indexOf(key);
        if (start < 0) return "";
        int valStart = start + key.length();
        int end = identity.indexOf('|', valStart);
        return end < 0 ? identity.substring(valStart) : identity.substring(valStart, end);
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
    /** Recognizes the confirmed Meta AI "Image edit" screen (title "Image edit" plus
     * top-left X/Close and/or top-right overflow menu, or edit composer). */
    static boolean isImageEditScreen(List<UiElementInfo> nodes) {
        if (nodes == null || nodes.isEmpty()) return false;
        boolean hasTitle = false;
        int screenWidth = 0;
        int screenHeight = 0;
        for (UiElementInfo e : nodes) if (hasBounds(e)) {
            screenWidth = Math.max(screenWidth, e.right);
            screenHeight = Math.max(screenHeight, e.bottom);
        }
        int titleBottomLimit = screenHeight >= 400 ? (int) (screenHeight * 0.24f) : 320;
        for (UiElementInfo e : nodes) {
            if (!hasBounds(e) || !e.enabled || e.editable) continue;
            if (e.bottom > titleBottomLimit) continue;
            String t = e.text == null ? "" : e.text.trim().toLowerCase(Locale.ROOT);
            String d = e.contentDesc == null ? "" : e.contentDesc.trim().toLowerCase(Locale.ROOT);
            if ("image edit".equals(t) || "image edit".equals(d)
                || t.equals("edit image") || d.equals("edit image")) {
                hasTitle = true;
                break;
            }
        }
        if (hasTitle) {
            return findImageEditCloseButton(nodes) != null
                || findImageEditOverflowButton(nodes) != null
                || isImageEditOverflowMenuOpen(nodes)
                || hasImageEditComposer(nodes);
        }
        return false;
    }

    /** Locates the top-left X (Close) control on the Image edit / viewer screen. */
    static UiElementInfo findImageEditCloseButton(List<UiElementInfo> nodes) {
        if (nodes == null || nodes.isEmpty()) return null;
        int screenWidth = 0;
        int screenHeight = 0;
        for (UiElementInfo e : nodes) if (hasBounds(e)) {
            screenWidth = Math.max(screenWidth, e.right);
            screenHeight = Math.max(screenHeight, e.bottom);
        }
        if (screenWidth < 200 || screenHeight < 400) return null;
        UiElementInfo best = null;
        int bestScore = 0;
        for (UiElementInfo e : nodes) {
            if (!hasBounds(e) || !e.enabled || e.editable || e.scrollable) continue;
            if (e.left > screenWidth * 0.28f || e.bottom > screenHeight * 0.22f) continue;
            int w = e.right - e.left;
            int h = e.bottom - e.top;
            if (w <= 0 || h <= 0 || w > screenWidth * 0.25f || h > screenHeight * 0.14f) continue;
            String txt = e.text == null ? "" : e.text.trim().toLowerCase(Locale.ROOT);
            String desc = e.contentDesc == null ? "" : e.contentDesc.trim().toLowerCase(Locale.ROOT);
            String vid = e.viewId == null ? "" : e.viewId.trim().toLowerCase(Locale.ROOT);
            boolean explicitClose = "close".equals(txt) || "close".equals(desc)
                || "x".equals(txt) || "\u00d7".equals(txt) || "\u2715".equals(txt)
                || "dismiss".equals(desc) || desc.contains("close")
                || vid.contains("close") || vid.contains("dismiss");
            boolean navBack = "navigate up".equals(desc) || "back".equals(desc);
            if (!explicitClose && !navBack) continue;
            int score = (explicitClose ? 4 : 2) + (e.clickable ? 2 : 0) + (!vid.isEmpty() ? 1 : 0);
            if (score > bestScore || (score == bestScore && best != null && e.clickable && !best.clickable)) {
                best = e;
                bestScore = score;
            }
        }
        return best;
    }

    /** True when the confirmed Image edit overflow popup (Save, Copy, Share) is currently displayed. */
    static boolean isImageEditOverflowMenuOpen(List<UiElementInfo> nodes) {
        if (nodes == null || nodes.isEmpty()) return false;
        boolean hasSave = false;
        boolean hasCopy = false;
        boolean hasShare = false;
        for (UiElementInfo e : nodes) {
            if (e == null || !e.enabled || e.editable) continue;
            String txt = e.text == null ? "" : e.text.trim().toLowerCase(Locale.ROOT);
            String desc = e.contentDesc == null ? "" : e.contentDesc.trim().toLowerCase(Locale.ROOT);
            String val = !txt.isEmpty() ? txt : desc;
            if (val.equals("save") || val.equals("save photo") || val.equals("save image") || val.equals("save to device")) {
                hasSave = true;
            } else if (val.equals("copy") || val.equals("copy image")) {
                hasCopy = true;
            } else if (val.equals("share") || val.equals("share image")) {
                hasShare = true;
            }
        }
        return hasSave && (hasCopy || hasShare);
    }

    /** Locates the exact Save option inside the Image edit overflow menu (Save, Copy, Share).
     * Prefers the Save entry positioned first above Copy/Share and supports non-clickable
     * child TextView labels wrapped by a clickable menu row. */
    static UiElementInfo findImageEditOverflowSaveOption(List<UiElementInfo> nodes) {
        if (nodes == null || nodes.isEmpty()) return null;
        int copyOrShareTop = Integer.MAX_VALUE;
        for (UiElementInfo e : nodes) {
            if (!hasBounds(e) || !e.enabled || e.editable) continue;
            String txt = e.text == null ? "" : e.text.trim().toLowerCase(Locale.ROOT);
            String desc = e.contentDesc == null ? "" : e.contentDesc.trim().toLowerCase(Locale.ROOT);
            String val = !txt.isEmpty() ? txt : desc;
            if (val.equals("copy") || val.equals("copy image") || val.equals("share") || val.equals("share image")) {
                if (e.top < copyOrShareTop) copyOrShareTop = e.top;
            }
        }
        UiElementInfo best = null;
        int bestScore = 0;
        for (UiElementInfo e : nodes) {
            if (e == null || !e.enabled || e.editable || e.scrollable) continue;
            String txt = e.text == null ? "" : e.text.trim().toLowerCase(Locale.ROOT);
            String desc = e.contentDesc == null ? "" : e.contentDesc.trim().toLowerCase(Locale.ROOT);
            String vid = e.viewId == null ? "" : e.viewId.trim().toLowerCase(Locale.ROOT);
            String combined = (txt + " " + desc + " " + vid).trim();
            if (combined.contains("save draft") || combined.contains("unsave")
                || combined.contains("saved") || combined.contains("cancel")
                || combined.contains("copy") || combined.contains("share")) {
                continue;
            }
            boolean exactSave = "save".equals(txt) || "save".equals(desc);
            boolean explicitSaveImage = "save image".equals(txt) || "save image".equals(desc)
                || "save photo".equals(txt) || "save photo".equals(desc)
                || "save to device".equals(txt) || "save to device".equals(desc);
            if (!exactSave && !explicitSaveImage) continue;
            boolean aboveCopyOrShare = hasBounds(e) && copyOrShareTop != Integer.MAX_VALUE && e.top <= copyOrShareTop + 12;
            int score = (explicitSaveImage ? 6 : 5)
                + (aboveCopyOrShare ? 4 : 0)
                + (e.clickable ? 2 : 0)
                + (hasBounds(e) ? 1 : 0);
            if (score > bestScore) {
                best = e;
                bestScore = score;
            } else if (score == bestScore && best != null && hasBounds(e) && hasBounds(best)) {
                if (e.top < best.top) best = e;
            }
        }
        return best;
    }

    /** Locates the top-right three-dot overflow menu (⋮) on the Image edit / viewer screen.
     * Falls back to an explicit top-right toolbar button aligned with Image edit / Close (X)
     * only when the Image edit screen itself is verified (never clicking Share or Close). */
    static UiElementInfo findImageEditOverflowButton(List<UiElementInfo> nodes) {
        if (nodes == null || nodes.isEmpty()) return null;
        UiElementInfo labeled = UiCheckHelper.findMoreOptionsAction(nodes);
        if (labeled != null) return labeled;
        int screenWidth = 0;
        int screenHeight = 0;
        for (UiElementInfo e : nodes) if (hasBounds(e)) {
            screenWidth = Math.max(screenWidth, e.right);
            screenHeight = Math.max(screenHeight, e.bottom);
        }
        if (screenWidth < 200 || screenHeight < 400) return null;
        UiElementInfo bestNamed = null;
        int bestNamedScore = 0;
        for (UiElementInfo e : nodes) {
            if (!hasBounds(e) || !e.enabled || e.editable || e.scrollable) continue;
            if (e.left < screenWidth * 0.70f || e.bottom > screenHeight * 0.22f) continue;
            String txt = e.text == null ? "" : e.text.trim().toLowerCase(Locale.ROOT);
            String desc = e.contentDesc == null ? "" : e.contentDesc.trim().toLowerCase(Locale.ROOT);
            String vid = e.viewId == null ? "" : e.viewId.trim().toLowerCase(Locale.ROOT);
            String id = (txt + " " + desc + " " + vid).trim();
            if (id.contains("share") || id.contains("close") || id.contains("download")
                || id.contains("save") || id.contains("done") || id.contains("cancel")) continue;
            boolean overflowHint = id.contains("more options") || id.contains("more_options")
                || id.contains("overflow") || id.contains("more_vert")
                || id.contains("options") || id.contains("menu")
                || "\u22ee".equals(txt) || "\u22ee".equals(desc)
                || "more".equals(txt) || "more".equals(desc);
            if (!overflowHint) continue;
            int score = (e.clickable ? 4 : 1) + (!vid.isEmpty() ? 2 : 0) + (!desc.isEmpty() ? 1 : 0);
            if (score > bestNamedScore) {
                bestNamed = e;
                bestNamedScore = score;
            }
        }
        if (bestNamed != null) return bestNamed;
        // Geometry fallback ONLY when an explicit "Image edit" header AND top-left Close button exist.
        boolean hasImageEditTitle = false;
        int titleCenterY = -1;
        for (UiElementInfo e : nodes) {
            if (!hasBounds(e) || !e.enabled || e.editable) continue;
            if (e.bottom > screenHeight * 0.24f) continue;
            String t = e.text == null ? "" : e.text.trim().toLowerCase(Locale.ROOT);
            String d = e.contentDesc == null ? "" : e.contentDesc.trim().toLowerCase(Locale.ROOT);
            if ("image edit".equals(t) || "image edit".equals(d)
                || "edit image".equals(t) || "edit image".equals(d)) {
                hasImageEditTitle = true;
                titleCenterY = (e.top + e.bottom) / 2;
                break;
            }
        }
        UiElementInfo closeBtn = findImageEditCloseButton(nodes);
        if (!hasImageEditTitle || closeBtn == null) return null;
        int bandY = titleCenterY >= 0 ? titleCenterY : (closeBtn.top + closeBtn.bottom) / 2;
        int bandHalf = Math.max(64, (closeBtn.bottom - closeBtn.top));
        UiElementInfo uniqueCandidate = null;
        for (UiElementInfo e : nodes) {
            if (!hasBounds(e) || !e.enabled || e.editable || e.scrollable || !e.clickable) continue;
            if (e.left < screenWidth * 0.78f || e.bottom > screenHeight * 0.22f) continue;
            int cy = (e.top + e.bottom) / 2;
            if (Math.abs(cy - bandY) > bandHalf) continue;
            int w = e.right - e.left;
            int h = e.bottom - e.top;
            if (w < 36 || h < 36 || w > screenWidth * 0.20f || h > screenHeight * 0.14f) continue;
            String id = label(e);
            if (id.contains("share") || id.contains("close") || id.contains("download")
                || id.contains("save") || id.contains("done") || id.contains("cancel")) continue;
            if (uniqueCandidate != null) return null;
            uniqueCandidate = e;
        }
        return uniqueCandidate;
    }

    static boolean isViewer(List<UiElementInfo> nodes) {
        if (hasImageEditComposer(nodes)) return true;
        if (isImageEditScreen(nodes)) return true;
        if (isImageEditOverflowMenuOpen(nodes)) return true;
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

    /** Verify the actual bottom composer, not a truncated public inspection preview.
     * Internal native inspection carries only normalized length and SHA-256. */
    static UiElementInfo verifiedComposerDraft(List<UiElementInfo> nodes, String expected, boolean requireFingerprint) {
        UiElementInfo composer=chatComposer(nodes);
        if (!hasBounds(composer) || !composer.enabled || !composer.editable
            || normalized(expected).length()<18) return null;
        if (composer.metaAiMessageReadback!=null)
            return composer.metaAiComposerHasText && composer.metaAiMessageReadback.matchesExact(expected)
                ? composer : null;
        // Non-production test/adaptive drivers may supply complete text instead.
        return !requireFingerprint && normalized(expected).equals(normalized(composer.text)) ? composer : null;
    }

    /** Do not use a screenshot hit after IME or composer geometry changes. */
    static boolean sameComposerGeometry(UiElementInfo first,UiElementInfo current) {
        return hasBounds(first) && hasBounds(current) && Math.abs(first.left-current.left)<=12
            && Math.abs(first.top-current.top)<=12 && Math.abs(first.right-current.right)<=12
            && Math.abs(first.bottom-current.bottom)<=12;
    }

    /** Semantic fallback must be an explicit Send button next to the verified draft.
     * Do not choose generic "Generate", previous response controls, or microphone. */
    static UiElementInfo explicitComposerSend(List<UiElementInfo> nodes, UiElementInfo composer) {
        if (nodes==null || !hasBounds(composer)) return null;
        UiElementInfo match=null;
        int edge=Math.max(96,(composer.right-composer.left)/4);
        for (UiElementInfo e:nodes) {
            if (!hasBounds(e) || !e.enabled || e.editable || !e.clickable) continue;
            String id=e.viewId.toLowerCase(Locale.ROOT);
            String text=e.text.trim().toLowerCase(Locale.ROOT);
            String desc=e.contentDesc.trim().toLowerCase(Locale.ROOT);
            boolean explicit=text.equals("send") || text.equals("भेजें") || desc.equals("send")
                || desc.equals("send message") || desc.equals("भेजें")
                || id.equals("send") || id.endsWith(":id/send") || id.endsWith(":id/send_button")
                || id.endsWith(":id/send_btn");
            int w=e.right-e.left,h=e.bottom-e.top;
            float x=(e.left+e.right)/2f,y=(e.top+e.bottom)/2f;
            if (!explicit || w<20 || h<20 || w>edge || h>edge
                || x<composer.right-edge || x>composer.right+edge
                || y<Math.max(composer.top,composer.bottom-edge) || y>composer.bottom+edge) continue;
            if (match!=null && (Math.abs(match.left-e.left)>12 || Math.abs(match.top-e.top)>12
                || Math.abs(match.right-e.right)>12 || Math.abs(match.bottom-e.bottom)>12)) return null;
            match=e;
        }
        return match;
    }

    /** A Reply field identifies a conversation, unlike the empty Ask Meta AI home.
     * Recover an offscreen sent bubble only while remaining in this chat. */
    static boolean canSeekPreviousPrompt(List<UiElementInfo> nodes, List<String> prompts) {
        UiElementInfo reply = chatComposer(nodes);
        if (!hasBounds(reply) || !reply.editable || reply.metaAiComposerHasText || isViewer(nodes)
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
        PreSendPromptScan scan = PRE_SEND_SCAN.get();
        if (scan != null) return scan.prepare(text).normalized;
        return text == null ? "" : text
            .replace('\u00a0', ' ')
            .replace('\u202f', ' ')
            .trim()
            .replaceAll("\\s+", " ");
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
        if (node.metaAiMessageReadback!=null) return node.metaAiMessageReadback.hasActualEllipsis();
        String text = promptText(node);
        return text.endsWith("...") || text.endsWith("…");
    }

    static int verifiedTextLength(UiElementInfo node) {
        return node==null?0:node.metaAiMessageReadback!=null?node.metaAiMessageReadback.length():promptText(node).length();
    }

    private static boolean exactPrompt(UiElementInfo node,String expected) {
        if (node==null) return false;
        if (node.metaAiMessageReadback!=null) {
            PreSendPromptScan scan = PRE_SEND_SCAN.get();
            return scan == null ? node.metaAiMessageReadback.matchesExact(expected)
                : node.metaAiMessageReadback.matchesPreparedExact(scan.prepare(expected));
        }
        String value=normalized(expected);
        return value.length()>=18 && !isCollapsedPrompt(node) && value.equals(promptText(node));
    }

    private static boolean partialPrompt(UiElementInfo node,String expected) {
        if (node==null) return false;
        if (node.metaAiMessageReadback!=null) {
            PreSendPromptScan scan = PRE_SEND_SCAN.get();
            return scan == null ? node.metaAiMessageReadback.matchesPrefix(expected)
                : node.metaAiMessageReadback.matchesPreparedPrefix(scan.prepare(expected));
        }
        String prefix=visiblePrefix(promptText(node)),target=normalized(expected);
        return prefix.length()>=40 && prefix.length()<target.length() && target.startsWith(prefix);
    }

    private static boolean candidatePrompt(UiElementInfo node,String expected) {
        return exactPrompt(node,expected)||partialPrompt(node,expected);
    }

    /** Package-visible wrapper for exact raw-readback or full-text prompt verification. */
    static boolean isExactPrompt(UiElementInfo node, String expected) {
        return exactPrompt(node, expected);
    }

    /** Reports the exact viewport/eligibility rejection reason for diagnostics. Empty string means accepted. */
    static String inspectPromptViewportReason(UiElementInfo node, UiElementInfo composer,
                                              List<String> prompts, int beforeY) {
        if (!hasBounds(node)) return "promptWithinViewport: invalid_or_empty_bounds";
        if (!node.enabled) return "promptWithinViewport: node_disabled";
        if (node.editable) return "promptWithinViewport: node_editable_composer";
        if (node.scrollable) return "promptWithinViewport: node_scrollable_container";
        int limit = hasBounds(composer) ? Math.min(beforeY, composer.top) : beforeY;
        if (node.bottom <= limit) return "";
        if (beforeY != Integer.MAX_VALUE) {
            return "promptWithinViewport: node.bottom(" + node.bottom + ")>beforeY(" + beforeY + ")";
        }
        if (node.left < 0 || node.top < 0) {
            return "promptWithinViewport: negative_origin(" + node.left + "," + node.top + ")";
        }
        // V1542: Never reject an otherwise exact-verified prompt solely because it extends
        // past the top header band or behind the bottom Reply composer.
        for (String expected : prompts) {
            if (exactPrompt(node, expected)) return "";
        }
        if (!hasBounds(composer)) return "promptWithinViewport: no_composer_for_unverified_overflow";
        if (node.top + 48 >= composer.top) {
            return "promptWithinViewport: below_composer_top(" + node.top + ">=" + (composer.top - 48) + ")";
        }
        return "promptWithinViewport: bottom_behind_composer_unverified(bottom=" + node.bottom + ",composerTop=" + composer.top + ")";
    }

    /** An expanded message can extend behind the fixed Reply composer or top header edge.
     * Only its exact full accessibility text/fingerprint may be considered in that case;
     * a visible prefix never authorizes a scene, and obscured area is never a gesture target. */
    private static boolean promptWithinViewport(UiElementInfo node, UiElementInfo composer,
                                                List<String> prompts, int beforeY) {
        return inspectPromptViewportReason(node, composer, prompts, beforeY).isEmpty();
    }

    /** Locate the exact verified outgoing prompt for index across full/clipped viewports.
     * Rejects duplicate identical saved prompts so cross-viewport identity stays unambiguous. */
    static UiElementInfo findExactPromptNode(List<UiElementInfo> nodes, List<String> prompts, int index) {
        if (nodes == null || prompts == null || index < 0 || index >= prompts.size()) return null;
        String expected = normalized(prompts.get(index));
        if (expected.length() < 18) return null;
        int copies = 0;
        for (String p : prompts) if (expected.equals(normalized(p))) copies++;
        if (copies != 1) return null;
        UiElementInfo best = null;
        for (UiElementInfo n : nodes) {
            if (n == null || !n.enabled || n.editable || n.scrollable) continue;
            if (!exactPrompt(n, expected)) continue;
            if (best == null || (hasBounds(n) && !hasBounds(best))
                || (hasBounds(n) && hasBounds(best) && (n.bottom > best.bottom
                    || (n.bottom == best.bottom && verifiedTextLength(n) > verifiedTextLength(best))))) {
                best = n;
            }
        }
        return best;
    }

    /** Match a visible node to a scene index (-1 if none or ambiguous across multiple prompts). */
    static int findMatchedPromptIndex(UiElementInfo node, List<String> prompts) {
        if (node == null || prompts == null || !node.enabled || node.editable || node.scrollable) return -1;
        int exactCount = 0, exactIdx = -1, partialCount = 0, partialIdx = -1;
        for (int i = 0; i < prompts.size(); i++) {
            String p = prompts.get(i);
            if (exactPrompt(node, p)) {
                exactCount++;
                exactIdx = i;
            } else if (partialPrompt(node, p)) {
                partialCount++;
                partialIdx = i;
            }
        }
        if (exactCount == 1) return exactIdx;
        if (exactCount > 1) return -1;
        return partialCount == 1 ? partialIdx : -1;
    }

    static boolean isOutgoingPromptLike(UiElementInfo e, List<String> prompts, int width) {
        if (!hasBounds(e) || !e.enabled || e.editable || e.scrollable) return false;
        if (prompts != null) {
            for (String p : prompts) {
                if (candidatePrompt(e, p)) return true;
            }
        }
        return e.metaAiMessageReadback != null && width >= 320
            && e.left >= width * .125f && e.right >= width * .76f && verifiedTextLength(e) >= 18
            && (e.className.toLowerCase(Locale.ROOT).contains("text")
                || !e.text.trim().isEmpty()
                || e.metaAiMessageReadback.hasDescription());
    }

    /** Returns the lowest bottom edge of any known other-scene prompt above beforeY (or -1). */
    static UiElementInfo findOtherScenePromptAbove(List<UiElementInfo> nodes, List<String> prompts,
                                                   int beforeY, int currentIndex) {
        if (nodes == null || prompts == null) return null;
        UiElementInfo best = null;
        for (UiElementInfo e : nodes) {
            if (!hasBounds(e) || !e.enabled || e.editable || e.scrollable) continue;
            if (e.top >= beforeY) continue;
            int idx = findMatchedPromptIndex(e, prompts);
            if (idx >= 0 && idx != currentIndex) {
                if (best == null || e.bottom > best.bottom) best = e;
            }
        }
        return best;
    }

    /** Returns the top edge of the first subsequent outgoing prompt below fromY (ignoring currentIndex). */
    static int findResponseBoundaryBelow(List<UiElementInfo> nodes, List<String> prompts,
                                         int fromY, int currentIndex) {
        UiElementInfo composer = chatComposer(nodes);
        int limit = hasBounds(composer) ? composer.top : Integer.MAX_VALUE;
        int width = hasBounds(composer) ? composer.right + Math.max(0, composer.left) : 0;
        if (nodes != null) {
            for (UiElementInfo e : nodes) if (hasBounds(e)) width = Math.max(width, e.right);
        }
        if (nodes == null) return limit;
        int boundary = limit;
        for (UiElementInfo e : nodes) {
            if (!hasBounds(e) || !e.enabled || e.editable || e.scrollable) continue;
            if (e.top < fromY + 12 || e.top >= boundary) continue;
            int matched = findMatchedPromptIndex(e, prompts);
            if (matched == currentIndex) continue;
            boolean otherKnown = matched >= 0 && matched != currentIndex;
            boolean unknownOutgoing = matched < 0 && isOutgoingPromptLike(e, null, width);
            if (otherKnown || unknownOutgoing) {
                boundary = e.top;
            }
        }
        return boundary;
    }

    /** Find the latest visible scene message (including an ambiguous collapsed prefix).
     * A shared prefix is an invitation to expand, never proof that the scene was sent. */
    static UiElementInfo latestScenePrompt(List<UiElementInfo> nodes, List<String> prompts) {
        if (nodes == null || prompts == null) return null;
        UiElementInfo composer = chatComposer(nodes);
        if (!hasBounds(composer)) return null;
        UiElementInfo latest = null;
        for (UiElementInfo node : nodes) {
            if (!promptWithinViewport(node,composer,prompts,Integer.MAX_VALUE)) continue;
            boolean matches=false;
            for (String prompt:prompts) if(candidatePrompt(node,prompt)){matches=true;break;}
            if (matches && (latest == null || node.bottom > latest.bottom
                || (node.bottom == latest.bottom && verifiedTextLength(node) > verifiedTextLength(latest)))) {
                latest = node;
            }
        }
        return latest;
    }

    static UiElementInfo collapsedCurrentCandidate(List<UiElementInfo> nodes, List<String> prompts, int index) {
        if (prompts == null || index < 0 || index >= prompts.size()) return null;
        UiElementInfo latest = latestScenePrompt(nodes, prompts);
        if (!hasBounds(latest) || !partialPrompt(latest,prompts.get(index))) return null;
        if (latest.metaAiMessageReadback==null) return isCollapsedPrompt(latest)?latest:null;
        // A genuine ellipsis or short visible prefix can be expanded. Never
        // toggle a long partially read expanded message as though it were collapsed.
        UiElementInfo composer=chatComposer(nodes);
        return hasBounds(composer) && latest.bottom<=composer.top
            && (isCollapsedPrompt(latest) || latest.bottom-latest.top<=composer.top*.26f) ? latest:null;
    }

    static UiElementInfo exactCurrentPromptAnchor(List<UiElementInfo> nodes, List<String> prompts, int index) {
        if(prompts==null||index<0||index>=prompts.size())return null;
        UiElementInfo anchor = uniquePromptAnchor(nodes, prompts, index, Integer.MAX_VALUE);
        return exactPrompt(anchor,prompts.get(index))?anchor:null;
    }

    /** For a previously submitted scene, the correct response may be ABOVE a newer
     * prompt. A complete native fingerprint can bind to that earlier turn, but only
     * a unique saved scene identity is allowed. A prefix alone never authorizes it. */
    static UiElementInfo exactCurrentTurnAnchor(List<UiElementInfo> nodes,List<String> prompts,int index) {
        UiElementInfo latest=exactCurrentPromptAnchor(nodes,prompts,index);
        if (latest!=null) return latest;
        if (nodes==null || prompts==null || index<0 || index>=prompts.size()) return null;
        String expected=normalized(prompts.get(index));
        int copies=0;
        for(String p:prompts)if(expected.equals(normalized(p)))copies++;
        if(copies!=1)return null;
        UiElementInfo composer=chatComposer(nodes),best=null;
        for(UiElementInfo n:nodes) {
            if(n.metaAiMessageReadback==null || !promptWithinViewport(n,composer,prompts,Integer.MAX_VALUE)
                || !exactPrompt(n,expected))continue;
            if(best==null || n.top>best.top || (n.top==best.top && verifiedTextLength(n)>verifiedTextLength(best)))best=n;
        }
        return best;
    }

    /** Collapse recovery must reuse the SAME bubble, rather than the latest prompt
     * in the viewport. The following turn can now be visible under its response. */
    static UiElementInfo collapsedCurrentCandidateNear(List<UiElementInfo> nodes,List<String> prompts,int index,
                                                       UiElementInfo reference) {
        if(!hasBounds(reference)||nodes==null||prompts==null||index<0||index>=prompts.size())return null;
        UiElementInfo composer=chatComposer(nodes);
        if(!hasBounds(composer))return null;
        UiElementInfo best=null;
        long score=Long.MAX_VALUE;
        for(UiElementInfo n:nodes) {
            if(!hasBounds(n)||!n.enabled||n.editable||n.scrollable||n.bottom>composer.top
                || !partialPrompt(n,prompts.get(index)))continue;
            if(!isCollapsedPrompt(n) && (n.metaAiMessageReadback==null || n.bottom-n.top>composer.top*.26f))continue;
            int dx=Math.abs(n.left-reference.left)+Math.abs(n.right-reference.right),dy=Math.abs(n.top-reference.top);
            if(Math.abs(n.left-reference.left)>48||Math.abs(n.right-reference.right)>48||dy>64)continue;
            long d=(long)dx*2+dy;
            if(d<score){best=n;score=d;}
        }
        return best;
    }

    /** Bound the response at the top of the next outgoing message, including a
     * collapsed prompt partly hidden behind Reply. Never search another turn's art. */
    static int responseBottom(List<UiElementInfo> nodes,List<String> prompts,UiElementInfo anchor) {
        UiElementInfo composer=chatComposer(nodes);
        if(!hasBounds(composer)||!hasBounds(anchor))return -1;
        int bottom=composer.top;
        int width=composer.right+Math.max(0,composer.left);
        for(UiElementInfo e:nodes)if(hasBounds(e))width=Math.max(width,e.right);
        for(UiElementInfo e:nodes) {
            if(!hasBounds(e)||!e.enabled||e.editable||e.scrollable||e.top<anchor.bottom+12||e.top>=bottom)continue;
            boolean known=false;
            for(String p:prompts)if(candidatePrompt(e,p)){known=true;break;}
            // Unknown outgoing messages are also boundaries: a right-aligned
            // text bubble OR generic View carrying contentDescription, not icons or artwork.
            boolean outgoing=e.metaAiMessageReadback!=null && width>=320
                && e.left>=width*.125f && e.right>=width*.76f && verifiedTextLength(e)>=18
                && (e.className.toLowerCase(Locale.ROOT).contains("text")
                    || !e.text.trim().isEmpty()
                    || e.metaAiMessageReadback.hasDescription());
            if(known||outgoing)bottom=e.top;
        }
        return bottom;
    }

    static UiElementInfo imageCardInTurn(List<UiElementInfo> nodes,List<String> prompts,UiElementInfo anchor) {
        if(!hasBounds(anchor))return null;
        int end=responseBottom(nodes,prompts,anchor);
        if(end<=anchor.bottom)return null;
        return imageCardBetween(nodes,anchor.bottom,end);
    }

    /** A collapsed message can only be reused as an identity in the same uninterrupted
     * expand/verify/collapse transaction, with the same text and position. */
    static boolean sameCollapsedPrompt(UiElementInfo before, UiElementInfo after) {
        if (!hasBounds(before) || !hasBounds(after)) return false;
        boolean same=before.metaAiMessageReadback!=null || after.metaAiMessageReadback!=null
            ? before.metaAiMessageReadback!=null && before.metaAiMessageReadback.sameIdentity(after.metaAiMessageReadback)
            : isCollapsedPrompt(before) && isCollapsedPrompt(after) && promptText(before).equals(promptText(after));
        return same && Math.abs(before.left-after.left)<=48 && Math.abs(before.right-after.right)<=48
            && Math.abs(before.top-after.top)<=64;
    }

    /** Aim at the chevron inside the message, not at any composer or Send control.
     * Prefer an explicit expand/collapse accessibility control, then a bounded bubble tap. */
    static float[] promptTogglePoint(List<UiElementInfo> nodes, UiElementInfo anchor, boolean expanding) {
        UiElementInfo composer = chatComposer(nodes);
        if (!hasBounds(anchor) || !hasBounds(composer) || anchor.editable || anchor.scrollable
            || anchor.top < composer.top*.02f || anchor.top+35 >= composer.top
            || (expanding && anchor.bottom > composer.top)) return null;
        UiElementInfo bubble = anchor;
        for (UiElementInfo e : nodes) {
            if (!hasBounds(e) || !e.enabled || e.editable || e.scrollable || !e.clickable) continue;
            if (e.left <= anchor.left && e.right >= anchor.right && e.top <= anchor.top && e.bottom >= anchor.bottom
                && e.top+35 < composer.top && anchor.top-e.top <= 80 && e.bottom-anchor.bottom <= 80
                && anchor.left-e.left <= 100 && e.right-anchor.right <= 140
                && (bubble == anchor || (long)(e.right-e.left)*(e.bottom-e.top)
                    < (long)(bubble.right-bubble.left)*(bubble.bottom-bubble.top))) bubble = e;
        }
        for (UiElementInfo e : nodes) {
            if (!hasBounds(e) || !e.enabled || e.editable || e.scrollable || e.bottom > composer.top) continue;
            String action = (e.text+" "+e.contentDesc+" "+e.viewId).trim().toLowerCase(Locale.ROOT);
            boolean named = expanding ? action.contains("expand") || action.contains("show more")
                || action.contains("read more") || action.contains("see more")
                || action.contains("chevron_down") || action.contains("chevron down")
                : action.contains("collapse") || action.contains("show less") || action.contains("read less")
                || action.contains("chevron_up") || action.contains("chevron up");
            if (named && e.left >= bubble.right-180 && e.right <= bubble.right+80
                && e.top >= bubble.top-40 && e.bottom <= bubble.top+180
                && e.right-e.left <= 180 && e.bottom-e.top <= 180) {
                return new float[]{(e.left+e.right)/2f,(e.top+e.bottom)/2f};
            }
        }
        return promptToggleGeometry(nodes,anchor,bubble,composer,false);
    }

    /** Native Meta AI exposes only the body-text rectangle on some builds. The
     * chevron is a separate painted control, to the right of that rectangle.
     * Measure the wide chat viewport instead of tapping inside the text. */
    private static float[] promptToggleGeometry(List<UiElementInfo> nodes, UiElementInfo anchor,
                                                UiElementInfo bubble, UiElementInfo composer,
                                                boolean alternate) {
        int width=bubble.right-bubble.left, height=bubble.bottom-bubble.top;
        if (width < 180 || height < 35) return null;
        int viewportRight = composer.right + Math.max(0,composer.left);
        for (UiElementInfo e : nodes) if (hasBounds(e)) viewportRight=Math.max(viewportRight,e.right);
        float x, y;
        // A wide outgoing message aligns to the right of the viewport. On
        // 1080px Meta AI the chevron is at x~975, not the text's x~880.
        boolean wideRight = viewportRight >= 320 && width >= viewportRight*.5f
            && anchor.left >= viewportRight*.07f && anchor.right >= viewportRight*.74f
            && composer.right >= viewportRight*.78f;
        if (wideRight) {
            x = viewportRight*.904f;
            // When the accessibility node is text-only its top is the first
            // line; a true enclosing message bubble starts ~one padding earlier.
            boolean enclosing = bubble != anchor || bubble.right >= viewportRight*.94f;
            float lineOffset = enclosing ? viewportRight*.047f : viewportRight*.016f;
            y = bubble.top + lineOffset;
            if (alternate) y += enclosing ? -viewportRight*.020f : viewportRight*.026f;
        } else {
            x = bubble.right-Math.min(64f,width*.08f);
            y = bubble.top+Math.min(60f,height*.22f);
            if (alternate) y = bubble.top+Math.min(22f,height*.15f);
        }
        return x >= anchor.left && x < viewportRight && y >= bubble.top && y < composer.top-20
            ? new float[]{x,y} : null;
    }

    static float[] alternatePromptTogglePoint(List<UiElementInfo> nodes, UiElementInfo anchor,
                                             boolean expanding) {
        UiElementInfo composer=chatComposer(nodes);
        if (!hasBounds(anchor) || !hasBounds(composer) || anchor.editable || anchor.scrollable
            || anchor.top < composer.top*.02f || anchor.top+35 >= composer.top
            || (expanding && anchor.bottom>composer.top)) return null;
        return promptToggleGeometry(nodes,anchor,anchor,composer,true);
    }

    /** True when an expanded exact prompt node corresponds to the same outgoing bubble
     * we just tapped to expand. In bottom-anchored chat lists, expansion commonly shifts
     * top upward by hundreds of pixels while keeping horizontal bounds and bottom anchored
     * (or enclosing the collapsed rectangle). Never accepts a separate bubble above/below. */
    static boolean sameExpandedBubble(UiElementInfo collapsed, UiElementInfo expanded) {
        if (!hasBounds(collapsed) || !hasBounds(expanded)) return false;
        if (Math.abs(expanded.left - collapsed.left) > 64
            || Math.abs(expanded.right - collapsed.right) > 64) return false;
        boolean topAnchored = Math.abs(expanded.top - collapsed.top) <= 96;
        boolean bottomAnchored = Math.abs(expanded.bottom - collapsed.bottom) <= 96;
        boolean enclosesCollapsed = expanded.top <= collapsed.top + 96
            && expanded.bottom >= collapsed.bottom - 96;
        return topAnchored || bottomAnchored || enclosesCollapsed;
    }

    private static boolean sameBubbleRegion(UiElementInfo a, UiElementInfo b) {
        if (!hasBounds(a) || !hasBounds(b)) return false;
        int overlapY = Math.min(a.bottom, b.bottom) - Math.max(a.top, b.top);
        return overlapY >= 20
            && Math.abs(a.bottom - b.bottom) <= 64
            && Math.abs(a.left - b.left) <= 100
            && Math.abs(a.right - b.right) <= 140;
    }

    /** The latest scene-prompt bubble must match this scene uniquely. A shared prefix,
     * or a later bubble for a different scene, cannot authorize a download. */
    static UiElementInfo uniquePromptAnchor(List<UiElementInfo> nodes, List<String> prompts,
                                            int index, int beforeY) {
        if (nodes == null || prompts == null || index < 0 || index >= prompts.size()) return null;
        UiElementInfo composer = chatComposer(nodes);
        UiElementInfo latest = null;
        int latestIndex = -1;
        boolean latestExact=false;
        for (UiElementInfo e : nodes) {
            if (!promptWithinViewport(e,composer,prompts,beforeY)) continue;
            int count=0,matched=-1,exactCount=0,exactIndex=-1;
            for (int i=0;i<prompts.size();i++) {
                String expected=prompts.get(i);
                if (exactPrompt(e,expected)){exactCount++;exactIndex=i;count++;matched=i;}
                else if (partialPrompt(e,expected)){count++;matched=i;}
            }
            if(count==0)continue;
            // Full fingerprint wins even when other saved prompts share the
            // same prefix. A raw partial fingerprint is never submission evidence.
            int candidate=exactCount==1?exactIndex:exactCount>1?-1
                :e.metaAiMessageReadback==null && count==1?matched:-1;
            boolean isExact=exactCount>0;
            if (latest == null) {
                latest=e;latestIndex=candidate;latestExact=isExact;
            } else if (sameBubbleRegion(e, latest)) {
                // A parent wrapper may sit a few pixels lower with a truncated preview
                // while its child TextView exposes the exact full prompt/fingerprint.
                // Prefer the proved full identity for the same bubble region.
                if (isExact && !latestExact) {
                    latest=e;latestIndex=candidate;latestExact=true;
                } else if (isExact == latestExact) {
                    if (e.bottom > latest.bottom && candidate == latestIndex) {
                        latest=e;
                    } else if (candidate != latestIndex) {
                        latestIndex=-1;
                    }
                }
            } else if (e.bottom > latest.bottom) {
                latest=e;latestIndex=candidate;latestExact=isExact;
            }
        }
        return latestIndex == index ? latest : null;
    }

    static UiElementInfo currentSceneCard(List<UiElementInfo> nodes, List<String> prompts, int index) {
        UiElementInfo exact=exactCurrentTurnAnchor(nodes,prompts,index);
        if(exact!=null && exact.metaAiMessageReadback!=null)return imageCardInTurn(nodes,prompts,exact);
        // Legacy/test drivers without native full-message readback keep their
        // original latest-turn guard. Never use a card above the current prompt.
        UiElementInfo card=imageCard(nodes);
        UiElementInfo latest=uniquePromptAnchor(nodes,prompts,index,Integer.MAX_VALUE);
        return card!=null && latest!=null && latest.bottom<=card.top?card:null;
    }
    static UiElementInfo promptAnchor(List<UiElementInfo> nodes, String expected) {
        if (expected == null || expected.length() < 18) return null;
        return uniquePromptAnchor(nodes, java.util.Collections.singletonList(expected), 0, Integer.MAX_VALUE);
    }
    static UiElementInfo imageCard(List<UiElementInfo> nodes) {
        return imageCardBetween(nodes,0,Integer.MAX_VALUE);
    }

    private static UiElementInfo imageCardBetween(List<UiElementInfo> nodes,int fromY,int toY) {
        if (nodes == null || isViewer(nodes)) return null;
        UiElementInfo best = null;
        UiElementInfo composer = chatComposer(nodes);
        int width = 0, composerTop = hasBounds(composer) ? composer.top : Integer.MAX_VALUE;
        for (UiElementInfo e : nodes) if (hasBounds(e)) {
            width = Math.max(width, e.right);
        }
        for (UiElementInfo e : nodes) {
            if (!hasBounds(e) || !e.enabled || e.editable || e.scrollable || e.top<fromY || e.bottom>toY) continue;
            String id = label(e), cls = e.className.toLowerCase(Locale.ROOT);
            if (id.contains("avatar") || id.contains("profile") || id.contains("logo")
                || id.contains("attachment") || id.contains("upload") || id.contains("send")
                || id.contains("prompt") || id.contains("share")) continue;
            int w = e.right - e.left, h = e.bottom - e.top;
            String viewId = e.viewId.toLowerCase(Locale.ROOT);
            String desc = e.contentDesc.trim().toLowerCase(Locale.ROOT);
            String txt = e.text.trim().toLowerCase(Locale.ROOT);
            boolean mediaItem = viewId.contains("conversation_media_item_")
                || desc.matches("^image\\s+\\d+$")
                || txt.matches("^image\\s+\\d+$");
            int minW = mediaItem ? Math.max(160, (int) (width * .30f)) : Math.max(180, (int) (width * .55f));
            double minAspect = mediaItem ? 0.55 : 0.65;
            if (w < minW || h < 150 || (long)w*h < (mediaItem ? 36000 : 60000)
                || e.bottom > composerTop || w < h * minAspect || w > h * 2.50) continue;
            boolean identified = mediaItem || cls.contains("image") || id.contains("generated image")
                || id.contains("generated photo") || id.contains("image preview") || id.contains("image result");
            boolean unlabeledCard = e.clickable && e.text.trim().isEmpty()
                && e.contentDesc.trim().isEmpty() && cls.endsWith("view");
            if (!identified && (!unlabeledCard || w < h * 1.35 || w > h * 2.25)) continue;
            // Latest fully visible media card; prefer clickable conversation_media_item_* wrapper over inner non-clickable View.
            if (best == null) {
                best = e;
            } else {
                boolean sameSpot = Math.abs(e.left - best.left) <= 48 && Math.abs(e.right - best.right) <= 48
                    && Math.abs(e.top - best.top) <= 48 && Math.abs(e.bottom - best.bottom) <= 48;
                if (sameSpot) {
                    if (e.clickable && !best.clickable) best = e;
                    else if (e.clickable == best.clickable && viewId.contains("conversation_media_item_")) best = e;
                } else if (e.bottom > best.bottom
                    || (e.bottom == best.bottom && w > best.right - best.left)) {
                    best = e;
                }
            }
        }
        return best;
    }

    /** True when a media card sits completely inside the safe visible area above Reply. */
    static boolean isMediaCardFullyVisible(UiElementInfo card, List<UiElementInfo> nodes) {
        if (!hasBounds(card) || nodes == null) return false;
        UiElementInfo composer = chatComposer(nodes);
        UiElementInfo history = findConversationHistoryList(nodes);
        int safeTop = hasBounds(history) ? Math.max(0, history.top) : 0;
        int safeBottom = hasBounds(composer) ? composer.top : Integer.MAX_VALUE;
        int h = card.bottom - card.top;
        return card.top >= safeTop && card.bottom <= safeBottom && h >= 150;
    }

    /** Finds a fully OR partially visible identified response media card within [fromY, toY]
     * (allowing bottom clipping behind the Reply composer so recovery can scroll it into view). */
    static UiElementInfo findPartialOrFullMediaCard(List<UiElementInfo> nodes, int fromY, int toY) {
        if (nodes == null || isViewer(nodes)) return null;
        UiElementInfo composer = chatComposer(nodes);
        int width = 0;
        int composerTop = hasBounds(composer) ? composer.top : Integer.MAX_VALUE;
        for (UiElementInfo e : nodes) if (hasBounds(e)) width = Math.max(width, e.right);
        UiElementInfo bestFull = null;
        UiElementInfo bestPartial = null;
        for (UiElementInfo e : nodes) {
            if (!hasBounds(e) || !e.enabled || e.editable || e.scrollable) continue;
            if (e.top < fromY || e.top >= Math.min(toY, composerTop)) continue;
            String id = label(e), cls = e.className.toLowerCase(Locale.ROOT);
            if (id.contains("avatar") || id.contains("profile") || id.contains("logo")
                || id.contains("attachment") || id.contains("upload") || id.contains("send")
                || id.contains("prompt") || id.contains("share")) continue;
            String viewId = e.viewId.toLowerCase(Locale.ROOT);
            String desc = e.contentDesc.trim().toLowerCase(Locale.ROOT);
            String txt = e.text.trim().toLowerCase(Locale.ROOT);
            boolean mediaItem = viewId.contains("conversation_media_item_")
                || desc.matches("^image\\s+\\d+$")
                || txt.matches("^image\\s+\\d+$");
            boolean identified = mediaItem || cls.contains("image") || id.contains("generated image")
                || id.contains("generated photo") || id.contains("image preview") || id.contains("image result");
            boolean unlabeledCard = e.clickable && e.text.trim().isEmpty()
                && e.contentDesc.trim().isEmpty() && cls.endsWith("view");
            int w = e.right - e.left;
            int visibleBottom = Math.min(e.bottom, Math.min(toY, composerTop));
            int visibleH = visibleBottom - e.top;
            int fullH = e.bottom - e.top;
            int minW = mediaItem ? Math.max(160, (int) (width * .30f)) : Math.max(180, (int) (width * .55f));
            if (w < minW || visibleH < 48 || fullH < 120) continue;
            if (!identified && (!unlabeledCard || w < fullH * 1.35 || w > fullH * 2.25)) continue;
            boolean full = e.bottom <= Math.min(toY, composerTop) && fullH >= 150
                && (long) w * fullH >= (mediaItem ? 36000 : 60000)
                && w >= fullH * (mediaItem ? 0.55 : 0.65) && w <= fullH * 2.50;
            if (full) {
                bestFull = pickPreferredMediaNode(bestFull, e, viewId);
            } else if (e.bottom <= toY || e.top < composerTop) {
                // Only treat a card extending beyond composerTop as partial if it doesn't cross a known next turn boundary.
                if (toY >= composerTop || e.top < toY) {
                    bestPartial = pickPreferredMediaNode(bestPartial, e, viewId);
                }
            }
        }
        return bestFull != null ? bestFull : bestPartial;
    }

    private static UiElementInfo pickPreferredMediaNode(UiElementInfo current, UiElementInfo candidate, String candidateViewId) {
        if (current == null) return candidate;
        boolean sameSpot = Math.abs(candidate.left - current.left) <= 48
            && Math.abs(candidate.right - current.right) <= 48
            && Math.abs(candidate.top - current.top) <= 48
            && Math.abs(candidate.bottom - current.bottom) <= 48;
        if (sameSpot) {
            if (candidate.clickable && !current.clickable) return candidate;
            if (candidate.clickable == current.clickable && candidateViewId.contains("conversation_media_item_")) {
                return candidate;
            }
            return current;
        }
        // Prefer the earliest (topmost) media card after the verified prompt so later responses are not skipped ahead.
        if (candidate.top < current.top
            || (candidate.top == current.top && (candidate.right - candidate.left) > (current.right - current.left))) {
            return candidate;
        }
        return current;
    }
}
