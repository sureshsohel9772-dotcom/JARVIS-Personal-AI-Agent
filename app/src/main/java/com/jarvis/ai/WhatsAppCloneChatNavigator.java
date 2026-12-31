package com.jarvis.ai;

import android.graphics.Rect;
import android.view.accessibility.AccessibilityNodeInfo;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * V1545 pure-Java WhatsApp Clone screen classifier, exact Meta AI conversation-row matcher,
 * empty-history welcome-screen validator, keyboard-open composer/Send geometry validator,
 * and fullscreen viewer hierarchy inspector.
 *
 * Strictly privacy-safe: never logs unrelated private chat titles or message contents.
 * Never blindly clicks the first chat row or uses hardcoded screen coordinates.
 */
final class WhatsAppCloneChatNavigator {

    // Mandatory V1545 diagnostic events (paired with all 14 V1544 events in WhatsAppCloneLauncher).
    static final String EVENT_CHATS_SCREEN_DETECTED = "WHATSAPP_CHATS_SCREEN_DETECTED";
    static final String EVENT_META_AI_ROW_FOUND = "WHATSAPP_META_AI_ROW_FOUND";
    static final String EVENT_META_AI_ROW_CLICKED = "WHATSAPP_META_AI_ROW_CLICKED";
    static final String EVENT_WELCOME_SCREEN_VERIFIED = "WHATSAPP_META_AI_WELCOME_VERIFIED";
    static final String EVENT_COMPOSER_CLICKED = "WHATSAPP_COMPOSER_CLICKED";
    static final String EVENT_PROMPT_INSERTED = "WHATSAPP_PROMPT_INSERTED";
    static final String EVENT_VIEWER_HIERARCHY_INSPECTED = "WHATSAPP_VIEWER_HIERARCHY_INSPECTED";

    // Explicit failure / progression reasons (WHATSAPP_CLONE_AUTO_ACTIVE must not stall post-launch).
    static final String REASON_CHAT_DISCOVERY_PENDING = "WHATSAPP_CHAT_DISCOVERY_PENDING";
    static final String REASON_META_AI_ROW_NOT_FOUND = "WHATSAPP_META_AI_ROW_NOT_FOUND";
    static final String REASON_AMBIGUOUS_META_AI_ROW = "WHATSAPP_META_AI_ROW_AMBIGUOUS";
    static final String REASON_CHAT_ROW_CLICK_FAILED = "WHATSAPP_META_AI_ROW_CLICK_FAILED";

    private static final int MAX_SNAPSHOT_NODES = 420;

    private WhatsAppCloneChatNavigator() {}

    enum ScreenKind {
        CHATS_LIST,
        META_AI_CHAT,
        META_AI_WELCOME,
        IMAGE_VIEWER,
        UNKNOWN
    }

    enum ViewerControlStrategy {
        DIRECT_DOWNLOAD_NODE,
        OVERFLOW_SAVE_NODE,
        VISUAL_FALLBACK,
        NONE
    }

    static final class NodeSnapshot {
        final String viewId;
        final String className;
        final String text;
        final String contentDesc;
        final boolean clickable;
        final boolean editable;
        final boolean visible;
        final boolean enabled;
        final boolean selected;
        final int left;
        final int top;
        final int right;
        final int bottom;

        NodeSnapshot(
            String viewId,
            String className,
            String text,
            String contentDesc,
            boolean clickable,
            boolean editable,
            boolean visible,
            boolean enabled,
            boolean selected,
            int left,
            int top,
            int right,
            int bottom
        ) {
            this.viewId = viewId != null ? viewId : "";
            this.className = className != null ? className : "";
            this.text = text != null ? text : "";
            this.contentDesc = contentDesc != null ? contentDesc : "";
            this.clickable = clickable;
            this.editable = editable;
            this.visible = visible;
            this.enabled = enabled;
            this.selected = selected;
            this.left = left;
            this.top = top;
            this.right = right;
            this.bottom = bottom;
        }

        int width() { return Math.max(0, right - left); }
        int height() { return Math.max(0, bottom - top); }
        int centerX() { return (left + right) / 2; }
        int centerY() { return (top + bottom) / 2; }
        String boundsString() { return "[" + left + "," + top + "][" + right + "," + bottom + "]"; }
    }

    static final class RowCandidate {
        final int listIndex;
        final String title;
        final String contentDesc;
        final String viewId;
        final boolean verifiedBadge;
        final boolean clickable;
        final int left;
        final int top;
        final int right;
        final int bottom;

        RowCandidate(
            int listIndex,
            String title,
            String contentDesc,
            String viewId,
            boolean verifiedBadge,
            boolean clickable,
            int left,
            int top,
            int right,
            int bottom
        ) {
            this.listIndex = listIndex;
            this.title = title != null ? title : "";
            this.contentDesc = contentDesc != null ? contentDesc : "";
            this.viewId = viewId != null ? viewId : "";
            this.verifiedBadge = verifiedBadge;
            this.clickable = clickable;
            this.left = left;
            this.top = top;
            this.right = right;
            this.bottom = bottom;
        }

        int centerX() { return (left + right) / 2; }
        int centerY() { return (top + bottom) / 2; }
        int width() { return Math.max(0, right - left); }
        int height() { return Math.max(0, bottom - top); }
        String boundsString() { return "[" + left + "," + top + "][" + right + "," + bottom + "]"; }
    }

    static final class RowMatchResult {
        final boolean found;
        final boolean ambiguous;
        final RowCandidate row;
        final String reason;

        RowMatchResult(boolean found, boolean ambiguous, RowCandidate row, String reason) {
            this.found = found;
            this.ambiguous = ambiguous;
            this.row = row;
            this.reason = reason != null ? reason : "";
        }
    }

    static final class ViewerControlPlan {
        final ViewerControlStrategy strategy;
        final NodeSnapshot targetNode;
        final NodeSnapshot closeNode;
        final boolean hasOverflowMenu;
        final boolean hasDirectDownload;
        final boolean hasOverflowSave;
        final String summary;

        ViewerControlPlan(
            ViewerControlStrategy strategy,
            NodeSnapshot targetNode,
            NodeSnapshot closeNode,
            boolean hasOverflowMenu,
            boolean hasDirectDownload,
            boolean hasOverflowSave,
            String summary
        ) {
            this.strategy = strategy;
            this.targetNode = targetNode;
            this.closeNode = closeNode;
            this.hasOverflowMenu = hasOverflowMenu;
            this.hasDirectDownload = hasDirectDownload;
            this.hasOverflowSave = hasOverflowSave;
            this.summary = summary != null ? summary : "";
        }
    }

    /**
     * Classifies the live WhatsApp Clone screen from a privacy-safe node snapshot.
     * Supports both active Meta AI history chats and empty-history welcome screens.
     */
    static ScreenKind detectScreenKind(List<NodeSnapshot> nodes, int winW, int winH) {
        if (nodes == null || nodes.isEmpty() || winW <= 0 || winH <= 0) {
            return ScreenKind.UNKNOWN;
        }
        int headerLimit = Math.round(winH * 0.16f);
        int composerMinBottom = Math.round(winH * 0.35f);
        boolean headerMeta = false;
        boolean headerChats = false;
        boolean hasSelectedChatsTab = false;
        boolean hasChatRowIds = false;
        boolean hasComposer = false;
        boolean hasHistoryMediaOrBubble = false;
        boolean hasWelcomeSuggestions = false;
        boolean hasViewerControls = false;

        for (NodeSnapshot n : nodes) {
            if (n == null || !n.visible) continue;
            String idLow = n.viewId.toLowerCase(Locale.ROOT);
            String txtLow = normalize(n.text);
            String descLow = normalize(n.contentDesc);

            // Header analysis (top 16%).
            if (n.bottom <= headerLimit && n.bottom > 0) {
                if (!n.editable) {
                    if (WhatsAppCloneAccessProbe.isMetaLabel(n.text)
                        || WhatsAppCloneAccessProbe.isMetaLabel(n.contentDesc)) {
                        headerMeta = true;
                    }
                    if (isChatsHeaderOrTab(txtLow) || isChatsHeaderOrTab(descLow)) {
                        headerChats = true;
                    }
                    if (isDirectDownloadNode(idLow, txtLow, descLow)
                        || isOverflowMenuNode(idLow, txtLow, descLow)) {
                        hasViewerControls = true;
                    }
                }
            }

            // Bottom/selected Chats tab signal.
            if ((n.selected || idLow.contains("tab")) && isChatsHeaderOrTab(txtLow.isEmpty() ? descLow : txtLow)) {
                hasSelectedChatsTab = true;
            }

            // Chat list row signal.
            if (idLow.endsWith(":id/conversations_row_contact_name")
                || idLow.endsWith(":id/contact_row_container")
                || idLow.endsWith(":id/conversations_row_header")
                || idLow.contains("conversations_list")) {
                hasChatRowIds = true;
            }

            // Composer detection (valid for both keyboard-closed and keyboard-open positions).
            if (n.editable && n.enabled && n.bottom >= composerMinBottom
                && !WhatsAppComposerVerifier.isSearchOrSuggestionField(idLow, descLow, "")) {
                hasComposer = true;
            }

            // Empty-history welcome screen suggestions.
            if (!n.editable && n.top >= headerLimit && n.bottom <= Math.round(winH * 0.88f)) {
                if (isWelcomeSuggestionLabel(txtLow) || isWelcomeSuggestionLabel(descLow)) {
                    hasWelcomeSuggestions = true;
                }
                if (idLow.endsWith(":id/message_text") || idLow.endsWith(":id/conversation_row_image")
                    || idLow.endsWith(":id/image_thumb") || idLow.contains("msg_bubble")) {
                    hasHistoryMediaOrBubble = true;
                }
            }

            // Fullscreen viewer signals outside composer.
            if (!n.editable && n.bottom <= Math.round(winH * 0.20f)
                && (isDirectDownloadNode(idLow, txtLow, descLow) || isOverflowSaveLabel(txtLow) || isOverflowSaveLabel(descLow))) {
                hasViewerControls = true;
            }
        }

        // Priority 1: Verified Meta AI conversation (with history OR empty-history welcome screen).
        if (headerMeta && hasComposer) {
            if (hasWelcomeSuggestions && !hasHistoryMediaOrBubble) {
                return ScreenKind.META_AI_WELCOME;
            }
            return ScreenKind.META_AI_CHAT;
        }
        // Priority 2: Fullscreen image viewer (no composer, viewer controls present).
        if (!hasComposer && hasViewerControls && !hasChatRowIds) {
            return ScreenKind.IMAGE_VIEWER;
        }
        // Priority 3: WhatsApp Chats list screen.
        if (hasChatRowIds || (headerChats && hasSelectedChatsTab) || (headerChats && !hasComposer && !headerMeta)) {
            return ScreenKind.CHATS_LIST;
        }
        return ScreenKind.UNKNOWN;
    }

    /**
     * Post-save return proof. Reuse the keyboard-aware chat classifier, not the legacy
     * viewer test which treats a composer above 65% of the display as absent.
     */
    static boolean isReturnedMetaAiChat(List<NodeSnapshot> nodes, int winW, int winH, boolean genuineHeader) {
        if (!genuineHeader) return false;
        ScreenKind kind = detectScreenKind(nodes, winW, winH);
        return kind == ScreenKind.META_AI_CHAT || kind == ScreenKind.META_AI_WELCOME;
    }

    /**
     * Finds the exact verified Meta AI conversation row in the Chats list.
     * Strictly rejects personal chats, groups, search bars, and ambiguous matches.
     * Never falls back to index 0.
     */
    static RowMatchResult findMetaAiConversationRow(List<RowCandidate> rows) {
        if (rows == null || rows.isEmpty()) {
            return new RowMatchResult(false, false, null, REASON_META_AI_ROW_NOT_FOUND);
        }
        List<RowCandidate> matches = new ArrayList<>();
        for (RowCandidate row : rows) {
            if (row == null) continue;
            if (row.width() < 80 || row.height() < 40) continue;
            String titleNorm = normalize(row.title);
            String descNorm = normalize(row.contentDesc);
            String idLow = row.viewId.toLowerCase(Locale.ROOT);

            // Reject search boxes, groups, broadcast lists, or personal contacts explicitly.
            if (idLow.contains("search") || idLow.contains("filter") || idLow.contains("fab")) continue;
            if (titleNorm.startsWith("ask meta ai") || descNorm.startsWith("ask meta ai")) continue;
            if (descNorm.contains("group") || descNorm.contains("community") || descNorm.contains("channel")) continue;

            boolean exactMetaTitle = WhatsAppCloneAccessProbe.isMetaLabel(row.title)
                || titleNorm.equals("meta ai");
            boolean verifiedIdentity = row.verifiedBadge
                || isVerifiedMetaRowLabel(row.contentDesc)
                || idLow.contains("meta_ai")
                || idLow.contains("ai_chat");

            if (exactMetaTitle && verifiedIdentity) {
                matches.add(row);
            }
        }
        if (matches.isEmpty()) {
            return new RowMatchResult(false, false, null, REASON_META_AI_ROW_NOT_FOUND);
        }
        if (matches.size() > 1) {
            return new RowMatchResult(false, true, null, REASON_AMBIGUOUS_META_AI_ROW);
        }
        return new RowMatchResult(true, false, matches.get(0), "");
    }

    /**
     * Inspects the actual accessibility hierarchy of an open WhatsApp Clone image viewer
     * BEFORE choosing Download/Save controls.
     */
    static ViewerControlPlan inspectViewerHierarchy(List<NodeSnapshot> nodes, int winW, int winH) {
        if (nodes == null || nodes.isEmpty() || winW <= 0 || winH <= 0) {
            return new ViewerControlPlan(ViewerControlStrategy.NONE, null, null, false, false, false, "EMPTY_HIERARCHY");
        }
        NodeSnapshot directDownload = null;
        NodeSnapshot overflowMenu = null;
        NodeSnapshot overflowSave = null;
        NodeSnapshot closeBtn = null;
        int topZone = Math.round(winH * 0.22f);

        for (NodeSnapshot n : nodes) {
            if (n == null || !n.visible || !n.enabled || n.editable) continue;
            String idLow = n.viewId.toLowerCase(Locale.ROOT);
            String txtLow = normalize(n.text);
            String descLow = normalize(n.contentDesc);

            if (closeBtn == null && n.bottom <= topZone && isCloseOrBackNode(idLow, txtLow, descLow)) {
                closeBtn = n;
            }
            if (directDownload == null && n.bottom <= topZone && isDirectDownloadNode(idLow, txtLow, descLow)) {
                directDownload = n;
                continue;
            }
            if (overflowMenu == null && n.bottom <= topZone && isOverflowMenuNode(idLow, txtLow, descLow)) {
                overflowMenu = n;
                continue;
            }
            if (overflowSave == null && isOverflowSaveLabel(txtLow.isEmpty() ? descLow : txtLow)
                && n.top >= 0 && n.bottom <= Math.round(winH * 0.65f)) {
                overflowSave = n;
            }
        }

        if (overflowSave != null) {
            return new ViewerControlPlan(
                ViewerControlStrategy.OVERFLOW_SAVE_NODE, overflowSave, closeBtn,
                overflowMenu != null, directDownload != null, true,
                "OVERFLOW_SAVE_NODE(" + overflowSave.boundsString() + ")"
            );
        }
        if (directDownload != null) {
            return new ViewerControlPlan(
                ViewerControlStrategy.DIRECT_DOWNLOAD_NODE, directDownload, closeBtn,
                overflowMenu != null, true, false,
                "DIRECT_DOWNLOAD_NODE(" + directDownload.boundsString() + ")"
            );
        }
        if (overflowMenu != null) {
            return new ViewerControlPlan(
                ViewerControlStrategy.OVERFLOW_SAVE_NODE, overflowMenu, closeBtn,
                true, false, false,
                "OVERFLOW_MENU_NODE(" + overflowMenu.boundsString() + ")"
            );
        }
        return new ViewerControlPlan(
            ViewerControlStrategy.VISUAL_FALLBACK, null, closeBtn,
            false, false, false,
            "NO_ACCESSIBILITY_SAVE_NODE_USE_VISUAL_FALLBACK"
        );
    }

    /**
     * Pure-Java geometry check verifying a green Send button beside the composer
     * works identically when the keyboard is open (higher Y) or closed (lower Y).
     */
    static boolean isSafeKeyboardOpenComposerAndSend(
        int sLeft, int sTop, int sRight, int sBottom,
        int cLeft, int cTop, int cRight, int cBottom,
        int winLeft, int winTop, int winRight, int winBottom
    ) {
        int winH = winBottom - winTop;
        if (winH <= 0) return false;
        // Composer must be below the chat header (16%) and safely within visible window (not hidden offscreen).
        if (cBottom < winTop + Math.round(winH * 0.30f)) return false;
        if (cBottom > winBottom) return false;
        return WhatsAppCloneSceneAssist.isSafeSendBounds(
            sLeft, sTop, sRight, sBottom,
            cLeft, cTop, cRight, cBottom,
            winLeft, winTop, winRight, winBottom
        );
    }

    static boolean isChatsHeaderOrTab(String norm) {
        return "chats".equals(norm) || "whatsapp".equals(norm) || "चैट".equals(norm)
            || "चैट्स".equals(norm) || "all".equals(norm);
    }

    static boolean isWelcomeSuggestionLabel(String norm) {
        if (norm == null || norm.isEmpty()) return false;
        return norm.contains("imagine ")
            || norm.equals("imagine")
            || norm.contains("generate an image")
            || norm.contains("create an image")
            || norm.contains("ask me anything")
            || norm.contains("ask meta ai")
            || norm.contains("try asking")
            || norm.contains("suggested")
            || norm.contains("what can i help")
            || norm.contains("how can i help")
            || norm.contains("इमेज बनाएं")
            || norm.contains("कुछ भी पूछें");
    }

    static boolean isVerifiedMetaRowLabel(CharSequence raw) {
        String s = normalize(raw);
        return s.contains("verified") || s.contains("official") || s.contains("सत्यापित")
            || s.contains("meta ai, verified") || s.contains("meta ai • verified");
    }

    static boolean isDirectDownloadNode(String idLow, String txtLow, String descLow) {
        if (idLow.endsWith(":id/download") || idLow.endsWith(":id/download_button")
            || idLow.endsWith(":id/menu_download") || idLow.endsWith(":id/save_button")) {
            return true;
        }
        return WhatsAppCloneAccessProbe.isDownloadLabel(txtLow)
            || WhatsAppCloneAccessProbe.isDownloadLabel(descLow);
    }

    static boolean isOverflowMenuNode(String idLow, String txtLow, String descLow) {
        if (idLow.endsWith(":id/menu_more") || idLow.endsWith(":id/overflow")
            || idLow.endsWith(":id/more_options") || idLow.endsWith(":id/menuitem_overflow")) {
            return true;
        }
        return "more options".equals(descLow) || "more".equals(descLow)
            || "अधिक विकल्प".equals(descLow) || "more options".equals(txtLow);
    }

    static boolean isOverflowSaveLabel(String norm) {
        return "save".equals(norm) || "download".equals(norm)
            || "save to gallery".equals(norm) || "save image".equals(norm)
            || "save to device".equals(norm) || "सेव करें".equals(norm) || "डाउनलोड".equals(norm);
    }

    static boolean isCloseOrBackNode(String idLow, String txtLow, String descLow) {
        if (idLow.endsWith(":id/back") || idLow.endsWith(":id/close") || idLow.endsWith(":id/navigate_up")) {
            return true;
        }
        return "back".equals(descLow) || "navigate up".equals(descLow) || "close".equals(descLow)
            || "वापस".equals(descLow) || "बंद करें".equals(descLow);
    }

    private static String normalize(CharSequence cs) {
        return cs == null ? "" : cs.toString().replaceAll("\\s+", " ").trim().toLowerCase(Locale.ROOT);
    }

    // ---- Android Accessibility bridge helpers (never log private chat text) ----

    static List<NodeSnapshot> captureSnapshot(AccessibilityNodeInfo root) {
        List<NodeSnapshot> out = new ArrayList<>();
        if (root == null) return out;
        ArrayDeque<AccessibilityNodeInfo> q = new ArrayDeque<>();
        q.add(AccessibilityNodeInfo.obtain(root));
        int visited = 0;
        try {
            while (!q.isEmpty() && visited++ < MAX_SNAPSHOT_NODES) {
                AccessibilityNodeInfo n = q.removeFirst();
                try {
                    Rect b = new Rect();
                    n.getBoundsInScreen(b);
                    out.add(new NodeSnapshot(
                        n.getViewIdResourceName(),
                        n.getClassName() != null ? n.getClassName().toString() : "",
                        n.getText() != null ? n.getText().toString() : "",
                        n.getContentDescription() != null ? n.getContentDescription().toString() : "",
                        n.isClickable(),
                        n.isEditable(),
                        n.isVisibleToUser(),
                        n.isEnabled(),
                        n.isSelected(),
                        b.left, b.top, b.right, b.bottom
                    ));
                    for (int i = 0; i < n.getChildCount() && q.size() < MAX_SNAPSHOT_NODES - visited; i++) {
                        AccessibilityNodeInfo ch = n.getChild(i);
                        if (ch != null) q.addLast(ch);
                    }
                } finally {
                    JarvisAccessibilityService.safeRecycle(n);
                }
            }
        } finally {
            while (!q.isEmpty()) JarvisAccessibilityService.safeRecycle(q.removeFirst());
        }
        return out;
    }

    static ViewerControlPlan inspectLiveViewer(JarvisAccessibilityService service, int windowId) {
        AccessibilityNodeInfo root = WhatsAppCloneAccessProbe.activeWhatsAppRoot(service);
        if (root == null) {
            return new ViewerControlPlan(ViewerControlStrategy.NONE, null, null, false, false, false, "NO_ACTIVE_ROOT");
        }
        try {
            if (root.getWindowId() != windowId) {
                return new ViewerControlPlan(ViewerControlStrategy.NONE, null, null, false, false, false, "WINDOW_MISMATCH");
            }
            Rect wb = new Rect();
            root.getBoundsInScreen(wb);
            return inspectViewerHierarchy(captureSnapshot(root), wb.width(), wb.height());
        } finally {
            JarvisAccessibilityService.safeRecycle(root);
        }
    }

    /**
     * Collects live chat-list rows safely without logging private chat names,
     * matches strictly the exact verified Meta AI row, and clicks it via ACTION_CLICK
     * (falling back to verified-bounds gesture tap).
     */
    static String tryOpenMetaAiFromChatsScreen(
        JarvisAccessibilityService service,
        String projectId,
        int scene,
        WhatsAppCloneLauncher.EventSink sink
    ) {
        AccessibilityNodeInfo root = WhatsAppCloneAccessProbe.activeWhatsAppRoot(service);
        if (root == null) return "NO_WHATSAPP_ROOT";
        int windowId = root.getWindowId();
        Rect winBounds = new Rect();
        root.getBoundsInScreen(winBounds);
        List<RowCandidate> rows = new ArrayList<>();
        List<AccessibilityNodeInfo> retainedRows = new ArrayList<>();
        ArrayDeque<AccessibilityNodeInfo> q = new ArrayDeque<>();
        AccessibilityNodeInfo scrollableList = null;
        try {
            List<NodeSnapshot> snap = captureSnapshot(root);
            ScreenKind kind = detectScreenKind(snap, winBounds.width(), winBounds.height());
            if (kind == ScreenKind.META_AI_CHAT || kind == ScreenKind.META_AI_WELCOME) {
                return "ALREADY_IN_META_AI_CHAT";
            }
            if (kind != ScreenKind.CHATS_LIST) {
                return "NOT_CHATS_SCREEN:" + kind.name();
            }
            if (sink != null) {
                sink.emit(EVENT_CHATS_SCREEN_DETECTED, "scene=" + scene + ",win=" + windowId);
            }

            q.add(AccessibilityNodeInfo.obtain(root));
            int visited = 0;
            int idx = 0;
            while (!q.isEmpty() && visited++ < MAX_SNAPSHOT_NODES) {
                AccessibilityNodeInfo n = q.removeFirst();
                try {
                    if (!n.isVisibleToUser() || n.isPassword()) continue;
                    String idLow = n.getViewIdResourceName() != null ? n.getViewIdResourceName().toLowerCase(Locale.ROOT) : "";
                    if (scrollableList == null && n.isScrollable()
                        && (idLow.contains("list") || idLow.contains("recycler") || idLow.contains("conversations"))) {
                        scrollableList = AccessibilityNodeInfo.obtain(n);
                    }
                    CharSequence txt = n.getText();
                    CharSequence desc = n.getContentDescription();
                    boolean looksMetaTitle = WhatsAppCloneAccessProbe.isMetaLabel(txt)
                        || (txt != null && normalize(txt).equals("meta ai"));
                    boolean looksRowId = idLow.endsWith(":id/conversations_row_contact_name")
                        || idLow.endsWith(":id/contact_row_container")
                        || idLow.endsWith(":id/conversations_row_header");
                    if (looksMetaTitle || (looksRowId && (WhatsAppCloneAccessProbe.isMetaLabel(txt) || WhatsAppCloneAccessProbe.isMetaLabel(desc)))) {
                        AccessibilityNodeInfo clickTarget = resolveRowClickTarget(n);
                        boolean badgeInRow = hasVerifiedBadgeInRow(clickTarget != null ? clickTarget : n);
                        Rect rb = new Rect();
                        (clickTarget != null ? clickTarget : n).getBoundsInScreen(rb);
                        String rowTitle = txt != null ? txt.toString() : "";
                        String rowDesc = desc != null ? desc.toString() : "";
                        if (clickTarget != null && rowDesc.isEmpty() && clickTarget.getContentDescription() != null) {
                            rowDesc = clickTarget.getContentDescription().toString();
                        }
                        rows.add(new RowCandidate(idx, rowTitle, rowDesc, n.getViewIdResourceName(),
                            badgeInRow, clickTarget != null && clickTarget.isClickable(),
                            rb.left, rb.top, rb.right, rb.bottom));
                        retainedRows.add(clickTarget != null ? clickTarget : AccessibilityNodeInfo.obtain(n));
                        idx++;
                    }
                    for (int i = 0; i < n.getChildCount() && q.size() < MAX_SNAPSHOT_NODES - visited; i++) {
                        AccessibilityNodeInfo ch = n.getChild(i);
                        if (ch != null) q.addLast(ch);
                    }
                } finally {
                    JarvisAccessibilityService.safeRecycle(n);
                }
            }

            RowMatchResult match = findMetaAiConversationRow(rows);
            if (!match.found) {
                if (match.ambiguous) return REASON_AMBIGUOUS_META_AI_ROW;
                // Scroll chat list down once safely if Meta AI row is off-screen.
                if (scrollableList != null) {
                    scrollableList.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD);
                    return "SCROLLED_CHATS_LIST";
                }
                return REASON_META_AI_ROW_NOT_FOUND;
            }
            if (sink != null) {
                sink.emit(EVENT_META_AI_ROW_FOUND, "scene=" + scene + ",bounds=" + match.row.boundsString());
            }
            AccessibilityNodeInfo target = retainedRows.get(match.row.listIndex);
            boolean clicked = target != null && target.isClickable()
                && target.performAction(AccessibilityNodeInfo.ACTION_CLICK);
            if (!clicked && target != null) {
                String g = service.tapCloneChatRow(
                    windowId, match.row.centerX(), match.row.centerY(),
                    winBounds.width(), winBounds.height(),
                    android.os.SystemClock.elapsedRealtime(), projectId, scene
                );
                clicked = "GESTURE_COMPLETED".equals(g);
            }
            if (clicked) {
                String pkg = root.getPackageName() != null ? root.getPackageName().toString() : WhatsAppCloneAccessProbe.PACKAGE;
                WhatsAppCloneSceneAssist.recordVerifiedRowClick(
                    projectId, pkg, windowId, android.os.SystemClock.elapsedRealtime(), true
                );
                if (sink != null) {
                    sink.emit(EVENT_META_AI_ROW_CLICKED, "scene=" + scene + ",bounds=" + match.row.boundsString());
                }
                return "ROW_CLICKED";
            }
            return REASON_CHAT_ROW_CLICK_FAILED;
        } finally {
            for (AccessibilityNodeInfo r : retainedRows) JarvisAccessibilityService.safeRecycle(r);
            while (!q.isEmpty()) JarvisAccessibilityService.safeRecycle(q.removeFirst());
            JarvisAccessibilityService.safeRecycle(scrollableList);
            JarvisAccessibilityService.safeRecycle(root);
        }
    }

    private static AccessibilityNodeInfo resolveRowClickTarget(AccessibilityNodeInfo node) {
        if (node == null) return null;
        if (node.isClickable() && node.isEnabled()) return AccessibilityNodeInfo.obtain(node);
        AccessibilityNodeInfo cur = node.getParent();
        for (int depth = 0; depth < 4 && cur != null; depth++) {
            if (cur.isClickable() && cur.isEnabled() && !cur.isScrollable()) {
                return cur;
            }
            AccessibilityNodeInfo next = cur.getParent();
            JarvisAccessibilityService.safeRecycle(cur);
            cur = next;
        }
        JarvisAccessibilityService.safeRecycle(cur);
        return null;
    }

    private static boolean hasVerifiedBadgeInRow(AccessibilityNodeInfo rowNode) {
        if (rowNode == null) return false;
        ArrayDeque<AccessibilityNodeInfo> q = new ArrayDeque<>();
        q.add(AccessibilityNodeInfo.obtain(rowNode));
        int visited = 0;
        try {
            while (!q.isEmpty() && visited++ < 28) {
                AccessibilityNodeInfo n = q.removeFirst();
                try {
                    if (WhatsAppCloneAccessProbe.isVerifiedLabel(n.getContentDescription())
                        || WhatsAppCloneAccessProbe.isVerifiedLabel(n.getText())
                        || isVerifiedMetaRowLabel(n.getContentDescription())) {
                        return true;
                    }
                    String idLow = n.getViewIdResourceName() != null ? n.getViewIdResourceName().toLowerCase(Locale.ROOT) : "";
                    if (idLow.contains("verified") || idLow.contains("badge") || idLow.contains("meta_ai")) {
                        return true;
                    }
                    for (int i = 0; i < n.getChildCount() && q.size() < 28 - visited; i++) {
                        AccessibilityNodeInfo ch = n.getChild(i);
                        if (ch != null) q.addLast(ch);
                    }
                } finally {
                    JarvisAccessibilityService.safeRecycle(n);
                }
            }
        } finally {
            while (!q.isEmpty()) JarvisAccessibilityService.safeRecycle(q.removeFirst());
        }
        return false;
    }
}
