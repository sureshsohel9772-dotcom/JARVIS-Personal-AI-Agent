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


    /** Allowlist only UI placeholder literals, including the Unicode ellipsis used by Meta AI.
     * Never expose arbitrary editable values through the private workflow inspection. */
    static String nativePlaceholderLabel(CharSequence raw) {
        if (raw==null) return "";
        String value=raw.toString().replace('\u00a0',' ').replace('\u202f',' ')
            .trim().replaceAll("\\s+"," ").replaceFirst("[.\\u2026\\s]+$","").trim();
        if ("Ask Meta AI".equalsIgnoreCase(value)) return "Ask Meta AI";
        if ("Message Meta AI".equalsIgnoreCase(value)) return "Message Meta AI";
        if ("Reply".equalsIgnoreCase(value)) return "Reply";
        return "";
    }

    static boolean nativeComposerHasText(CharSequence raw,CharSequence hint,boolean showingHint) {
        String value=raw==null?"":raw.toString().trim();
        String actualHint=hint==null?"":hint.toString().trim();
        return !showingHint && !value.isEmpty() && !value.equals(actualHint)
            && nativePlaceholderLabel(value).isEmpty();
    }

    static String nativeComposerInspectionHint(CharSequence raw,CharSequence hint,boolean showingHint) {
        String label=nativePlaceholderLabel(hint);
        if (!label.isEmpty()) return label;
        if (!nativeComposerHasText(raw,hint,showingHint)) return nativePlaceholderLabel(raw);
        return "";
    }

    /** Handle native Compose split semantics: an empty editable may have no name,
     * while an independent non-clickable placeholder is drawn within its bounds. */
    static String nativeComposerIdentity(List<UiElementInfo> nodes,UiElementInfo composer) {
        if (!isSafeNativeEditor(composer)) return "";
        String own=(composer.hintText+" "+composer.contentDesc+" "+composer.text).toLowerCase(Locale.ROOT);
        String id=composer.viewId.toLowerCase(Locale.ROOT);
        if (own.contains("reply") || id.contains("reply")) return "REPLY";
        if (own.contains("ask meta ai") || own.contains("message meta ai")) return "HOME";
        if (nodes==null) return "";
        // The text label must be within the editor, never another conversation turn.
        int matches=0;
        String found="";
        int margin=Math.max(12,Math.min(40,(composer.right-composer.left)/24));
        for (UiElementInfo e:nodes) {
            if (!hasBounds(e) || !e.enabled || e.editable || e.clickable || e.scrollable) continue;
            if (e.left<composer.left-margin || e.right>composer.right+margin
                || e.top<composer.top-margin || e.bottom>composer.bottom+margin) continue;
            String label=nativePlaceholderLabel(e.text);
            if (label.isEmpty()) label=nativePlaceholderLabel(e.contentDesc);
            if (label.isEmpty()) label=nativePlaceholderLabel(e.hintText);
            if (label.isEmpty()) continue;
            String type="Reply".equals(label)?"REPLY":"HOME";
            if (matches>0 && !found.equals(type)) return "";
            found=type;
            matches++;
        }
        if (!found.isEmpty()) return found;

        // Some native Compose builds expose neither the raw hint nor its text child.
        // In that case require the unique editor, the exact Meta AI home title, and
        // the adjacent Instant+voice toolbar. Do not infer HOME from an editor alone.
        int editors=0;
        boolean header=false,mode=false,voice=false;
        int width=composer.right-composer.left;
        for (UiElementInfo e:nodes) {
            if (!hasBounds(e) || !e.enabled) continue;
            if (e.editable) { editors++; continue; }
            if (e.scrollable) continue;
            String label=e.text.trim().toLowerCase(Locale.ROOT);
            String desc=e.contentDesc.trim().toLowerCase(Locale.ROOT);
            String resource=e.viewId.toLowerCase(Locale.ROOT);
            if (e.bottom<composer.top*.35f && (label.equals("meta ai")||desc.equals("meta ai"))) header=true;
            if (e.top<composer.top-margin || e.bottom>composer.bottom+Math.max(120,width*.28f)) continue;
            if (label.equals("instant") || desc.equals("instant")) mode=true;
            if (e.left>composer.left+width*.55f && (desc.contains("voice") || desc.contains("microphone")
                || resource.contains("voice") || resource.contains("microphone"))) voice=true;
        }
        return editors==1 && header && mode && (voice || composer.metaAiFocusedEditor) ? "HOME" : "";
    }

    /** Empty home contains the centered Meta logo and toolbar ImageViews.
     * Generic ImageView is not proof of generated art. Preserve conservative
     * blocking for identified response media and card-sized ambiguous images. */
    static boolean hasHomeBlockingMedia(List<UiElementInfo> nodes,UiElementInfo composer) {
        if (nodes==null || !hasBounds(composer)) return true;
        if (imageCard(nodes)!=null) return true;
        int width=composer.right-composer.left;
        for (UiElementInfo e:nodes) {
            if (!hasBounds(e) || !e.enabled || e.editable || e.scrollable || !isResponseMediaLabelOrId(e)) continue;
            String id=label(e);
            String desc=e.contentDesc.trim().toLowerCase(Locale.ROOT);
            String txt=e.text.trim().toLowerCase(Locale.ROOT);
            if (id.contains("conversation_media_item_") || id.contains("generated image") ||
                id.contains("generated photo") || id.contains("image preview") || id.contains("image result")
                || desc.matches("^image\\s+\\d+$") || txt.matches("^image\\s+\\d+$")) return true;
            int w=e.right-e.left,h=e.bottom-e.top;
            if (e.bottom<=composer.top && w>=Math.max(160,width*.35f) && h>=Math.max(150,width*.22f)) return true;
        }
        return false;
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

    /** A viewer close is only the unique top-left control on a verified viewer.
     * Never match chat headers, share, dismiss dialogs or arbitrary text. */
    static UiElementInfo viewerClose(List<UiElementInfo> nodes) {
        if (!isViewer(nodes)) return null;
        int w=0,h=0;
        for (UiElementInfo e:nodes) if (hasBounds(e)) { w=Math.max(w,e.right); h=Math.max(h,e.bottom); }
        if (w<200 || h<400) return null;
        UiElementInfo share=shareAnchor(nodes), found=null;
        for (UiElementInfo e:nodes) {
            if (!hasBounds(e) || !e.enabled || e.editable || e.scrollable) continue;
            String d=e.contentDesc.trim().toLowerCase(Locale.ROOT);
            String t=e.text.trim().toLowerCase(Locale.ROOT);
            String id=e.viewId.toLowerCase(Locale.ROOT);
            boolean named=d.equals("close") || d.equals("close image") || d.equals("close viewer")
                || t.equals("close") || t.equals("close image") || t.equals("close viewer")
                || id.endsWith("/close_button") || id.endsWith("/viewer_close") || id.endsWith("/close_image");
            if (!named || e.right>w*.25f || e.bottom>h*.22f || e.right-e.left>w*.22f
                || e.bottom-e.top>w*.22f) continue;
            if (share!=null && Math.abs((e.top+e.bottom)-(share.top+share.bottom))>w*.12f) continue;
            if (found!=null && (Math.abs(found.left-e.left)>12 || Math.abs(found.top-e.top)>12
                || Math.abs(found.right-e.right)>12 || Math.abs(found.bottom-e.bottom)>12)) return null;
            if (found==null || e.clickable) found=e;
        }
        return found;
    }

    /** Native input identity cannot be inferred from a search/login/image-edit field. */
    static boolean isSafeNativeEditor(UiElementInfo e) {
        if (!hasBounds(e) || !e.editable || !e.enabled || e.scrollable) return false;
        String id=(e.viewId+" "+e.hintText+" "+e.contentDesc).toLowerCase(Locale.ROOT);
        return !id.contains("search") && !id.contains("password") && !id.contains("email")
            && !id.contains("username") && !id.contains("phone number") && !id.contains("captcha")
            && !id.contains("describe your changes") && !id.contains("describe changes");
    }

    /** Private inspection returns only the focused flag and fingerprints, never raw draft text.
     * An anonymous editor is eligible for OCR only when it is the single safe visible field. */
    static UiElementInfo anonymousEmptyNativeEditor(List<UiElementInfo> nodes) {
        if (nodes==null || isViewer(nodes)) return null;
        UiElementInfo only=null;
        for (UiElementInfo e:nodes) {
            if (!hasBounds(e) || !e.enabled || !e.editable) continue;
            if (only!=null || !isSafeNativeEditor(e) || e.metaAiComposerHasText
                || (!e.text.trim().isEmpty() && nativePlaceholderLabel(e.text).isEmpty())) return null;
            only=e;
        }
        return only!=null && nativeComposerIdentity(nodes,only).isEmpty()?only:null;
    }

    /** Native Meta AI may expose stale editable nodes above the real bottom Reply composer.
     * Use field identity, not the input's draft text, to locate that composer. */
    static UiElementInfo chatComposer(List<UiElementInfo> nodes) {
        if (nodes == null || isViewer(nodes)) return null;
        UiElementInfo best = null;
        for (UiElementInfo e : nodes) {
            if (!isSafeNativeEditor(e)) continue;
            String identity = (e.hintText + " " + e.contentDesc + " " + e.viewId)
                .trim().toLowerCase(Locale.ROOT);
            String value = e.text.trim().toLowerCase(Locale.ROOT);
            boolean named = identity.contains("reply") || identity.contains("ask meta ai")
                || identity.contains("message meta ai") || identity.contains("composer")
                || value.equals("reply...") || value.equals("reply…") || value.equals("reply");
            if (named && (best == null || e.top > best.top)) best = e;
        }
        if (best != null) return best;
        UiElementInfo focused=null, unique=null;
        boolean multiple=false;
        for (UiElementInfo e:nodes) {
            if (!isSafeNativeEditor(e)) continue;
            if (unique!=null) multiple=true;
            else unique=e;
            if (e.metaAiFocusedEditor) {
                if (focused!=null) return null;
                focused=e;
            }
        }
        if (focused!=null) return focused;
        if (unique!=null) return multiple?null:unique;
        // Legacy/test drivers may omit bounds; strict native actions still require bounds.
        UiElementInfo fallback=UiCheckHelper.findPromptInputField(nodes);
        return fallback!=null && !hasBounds(fallback)?fallback:null;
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
        if (node.metaAiMessageReadback!=null) return node.metaAiMessageReadback.matchesExact(expected);
        String actual=promptText(node);
        if(actual.length()<18 || isCollapsedPrompt(node))return false;
        String value=normalized(expected);
        return value.length()>=18 && value.equals(actual);
    }

    private static boolean partialPrompt(UiElementInfo node,String expected) {
        if (node==null) return false;
        if (node.metaAiMessageReadback!=null) return node.metaAiMessageReadback.matchesPrefix(expected);
        String prefix=visiblePrefix(promptText(node));
        if(prefix.length()<40)return false;
        String target=normalized(expected);
        return prefix.length()<target.length() && target.startsWith(prefix);
    }

    private static boolean candidatePrompt(UiElementInfo node,String expected) {
        return exactPrompt(node,expected)||partialPrompt(node,expected);
    }

    /** An expanded message can extend behind the fixed Reply composer. Only its exact
     * full accessibility text may be considered in that case; a visible prefix never
     * authorizes a scene, and none of the obscured area is a valid gesture target. */
    private static boolean promptWithinViewport(UiElementInfo node, UiElementInfo composer,
                                                List<String> prompts, int beforeY) {
        if (!hasBounds(node) || !node.enabled || node.editable || node.scrollable) return false;
        int limit = hasBounds(composer) ? Math.min(beforeY, composer.top) : beforeY;
        if (node.bottom <= limit) return true;
        if (!hasBounds(composer) || beforeY != Integer.MAX_VALUE
            || node.bottom <= 0 || node.top >= composer.top
            || node.right <= 0) return false;
        // A clipped logical message may still expose its complete accessibility
        // text. Exact identity is independent of whether its top edge is visible.
        for (String expected : prompts) if (exactPrompt(node,expected)) return true;
        return false;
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
        return responseBoundaryBelow(nodes,prompts,anchor.bottom+12);
    }

    /** First outgoing turn below a proven response start; used by viewport continuity. */
    static int responseBoundaryBelow(List<UiElementInfo> nodes,List<String> prompts,int fromY) {
        UiElementInfo composer=chatComposer(nodes);
        if(!hasBounds(composer))return -1;
        UiElementInfo list=findConversationHistoryList(nodes);
        int bottom=hasBounds(list)?Math.min(composer.top,list.bottom):composer.top;
        int width=composer.right+Math.max(0,composer.left);
        for(UiElementInfo e:nodes)if(hasBounds(e))width=Math.max(width,e.right);
        for(UiElementInfo e:nodes) {
            if(!hasBounds(e)||!e.enabled||e.editable||e.scrollable||e.top<fromY||e.top>=bottom)continue;
            boolean known=false;
            for(String p:prompts)if(candidatePrompt(e,p)){known=true;break;}
            // Unknown outgoing messages are also boundaries: a right-aligned
            // text bubble OR generic View carrying contentDescription, not icons or artwork.
            boolean outgoing=e.metaAiMessageReadback!=null && width>=320
                && e.left>=width*.125f && e.right>=width*.76f
                && e.left-(width-e.right)>=width*.045f && verifiedTextLength(e)>=18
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
    /** Cross-viewport selection requires a single identified, fully visible media region. */
    static UiElementInfo uniqueIdentifiedResponseCard(List<UiElementInfo> nodes,int fromY,int toY) {
        if(nodes==null||toY<=fromY||isViewer(nodes))return null;
        java.util.ArrayList<UiElementInfo> qualified=new java.util.ArrayList<>();
        for(UiElementInfo n:nodes) {
            if(n==null||!isResponseMediaLabelOrId(n)||!hasBounds(n)||!n.enabled
                ||n.editable||n.scrollable||n.top<fromY||n.bottom>toY)continue;
            int w=n.right-n.left,h=n.bottom-n.top;
            // Count plausible partial media as competing regions, even when
            // it is too clipped to be a reliable target by itself.
            if(w<240||h<80||(long)w*h<20000)continue;
            // Only explicit media items or generated-image semantics.
            String id=n.viewId.toLowerCase(Locale.ROOT),desc=n.contentDesc.trim().toLowerCase(Locale.ROOT);
            if(!id.contains("conversation_media_item_")&&!desc.matches("^image\\s+\\d+$")
                &&!desc.contains("generated image")&&!desc.contains("image preview")
                &&!desc.contains("image result"))continue;
            boolean merged=false;
            for(int i=0;i<qualified.size();i++){
                UiElementInfo old=qualified.get(i);
                if(Math.abs(n.left-old.left)<=48&&Math.abs(n.right-old.right)<=48
                    &&Math.abs(n.top-old.top)<=48&&Math.abs(n.bottom-old.bottom)<=48){
                    if(n.clickable&&!old.clickable)qualified.set(i,n);
                    merged=true;break;
                }
            }
            if(!merged)qualified.add(n);
        }
        if(qualified.size()!=1)return null;
        UiElementInfo chosen=qualified.get(0);
        int w=chosen.right-chosen.left,h=chosen.bottom-chosen.top;
        return w>=240&&h>=150&&(long)w*h>=60000&&w>=h*.65&&w<=h*2.5?chosen:null;
    }

    static int exactKnownSceneIndex(UiElementInfo node,List<String> prompts) {
        if(node==null||node.metaAiMessageReadback==null)return -1;
        int match=-1;
        for(int i=0;i<prompts.size();i++)if(node.metaAiMessageReadback.matchesExact(prompts.get(i))){
            if(match>=0)return -1;
            match=i;
        }
        return match;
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
}
