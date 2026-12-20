package com.jarvis.ai;

import com.jarvis.ai.AutomationDriver.UiElementInfo;
import java.text.ParsePosition;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Read-only UI identification for recovering an already-submitted Flow generation. */
final class FlowDownloadRecovery {
    private FlowDownloadRecovery() {}
    private static final long LEGACY_PROJECT_WINDOW_MS = 180_000L;
    private static final long CLOCK_MARGIN_MS = 60_000L;
    static final String VISUAL_NODE = "FlowVisualNavigation";
    static final String VERIFIED_DETAIL_TOOLBAR = "Verified Flow video detail toolbar";
    private static final Pattern DATE_TITLE = Pattern.compile(
        "(?i)(?<![a-z0-9])(jan|feb|mar|apr|may|jun|jul|aug|sep|oct|nov|dec)\\s+(\\d{1,2})\\s*,\\s*(\\d{1,2}):([0-5]\\d)\\s*([ap])\\s*\\.?\\s*m\\.?(?![a-z])"
    );

    /** Handles Compose's merged accessibility descriptions, Unicode spaces, and OCR text lines. */
    static String extractDateTitle(String raw) {
        Matcher m = DATE_TITLE.matcher(normalize(raw));
        if (!m.find()) return "";
        String month = m.group(1).substring(0, 1).toUpperCase(Locale.US) + m.group(1).substring(1).toLowerCase(Locale.US);
        String canonical = String.format(Locale.US, "%s %d, %02d:%s %sm", month,
            Integer.parseInt(m.group(2)), Integer.parseInt(m.group(3)), m.group(4), m.group(5).toLowerCase(Locale.US));
        return m.find() ? "" : canonical; // a merged container listing multiple projects is not a row
    }

    static String visibleProjectDates(List<UiElementInfo> elements) {
        List<String> dates = new ArrayList<>();
        if (elements != null) for (UiElementInfo e : elements) {
            if (e == null || e.editable) continue;
            String d = dateLabel(e);
            if (!d.isEmpty() && !dates.contains(d)) dates.add(d);
            if (dates.size() >= 8) break;
        }
        return dates.toString();
    }

    private static String dateLabel(UiElementInfo e) {
        String a = extractDateTitle(e.text), b = extractDateTitle(e.contentDesc);
        if (!a.isEmpty() && !b.isEmpty() && !sameTitle(a, b)) return "";
        return !a.isEmpty() ? a : b;
    }

    static boolean isVisual(UiElementInfo n) {
        return n != null && VISUAL_NODE.equals(n.className);
    }

    /** OCR output is limited to project timestamps and exact navigation labels; never persist arbitrary screen text. */
    static String navigationLabel(String raw) {
        String failed = FlowGenerationFailure.visualLabel(raw);
        if (!failed.isEmpty()) return failed;
        String date = extractDateTitle(raw);
        if (!date.isEmpty()) return date;
        String n = normalize(raw);
        if (n.matches("(?i)^Projects\\s*(?:\\+\\s*New)?$")) return "Projects";
        if (n.matches("(?i)^Google Flow\\s*[^a-z0-9]*$")) return "Google Flow";
        if (n.matches("(?i)^Veo\\s+\\d+(?:\\.\\d+)?(?:\\s*[-–|].*|\\s+.*)?$")) return "FLOW_VIDEO_MODEL";
        if (n.matches("(?i)^Choose a resolution to download[.]?$")) return "Choose a resolution to download";
        if (n.matches("(?i)^720p\\s*(?:[|·-]\\s*)?Original size$")) return "720p Original size";
        if (n.matches("(?i)^Processing media[.]*$")) return "Processing media";
        if (n.matches("(?i)^Media downloaded[.]?(?:\\s+.*)?$")) return "Media downloaded";
        String[] labels = {"Google Flow", "Projects", "+ New", "New", "Animate photo", "Edit video", "Edit photo",
            "All", "Images", "Videos", "Download", "Download video", "Save video", "More options", "Play video",
            "Generating", "Generating video...", "Cancel", "Edit", "Rename", "Reuse prompt", "Favourite", "Favorite", "Share", "Share link", "Share to YouTube", "Report", "Move to trash", "720p", "Original size"};
        for (String label : labels) if (n.equalsIgnoreCase(label)) return label;
        return "";
    }

    static boolean hasLabel(List<UiElementInfo> elements, String label) {
        if (elements != null) for (UiElementInfo e : elements) {
            if (e != null && !e.editable && (exact(e, label)
                || sameTitle(navigationLabel(e.text), label) || sameTitle(navigationLabel(e.contentDesc), label))) return true;
        }
        return false;
    }

    static boolean isVideoMenu(List<UiElementInfo> elements) {
        if (!hasLabel(elements, "Download")) return false;
        int anchors = 0;
        for (String label : new String[]{"Rename", "Reuse prompt", "Favourite", "Favorite", "Share", "Report"}) {
            if (hasLabel(elements, label)) anchors++;
        }
        return anchors >= 2 && !isHome(elements) && !isProjectLibrary(elements);
    }

    static boolean isDownloadDialog(List<UiElementInfo> elements) {
        return hasLabel(elements, "Download video")
            && (hasLabel(elements, "Choose a resolution to download") || hasLabel(elements, "720p Original size")
                || (hasLabel(elements, "720p") && hasLabel(elements, "Original size")))
            && !isHome(elements) && !isProjectLibrary(elements);
    }

    static boolean isVideoDetail(List<UiElementInfo> elements) {
        if (elements == null || isHome(elements) || isProjectLibrary(elements) || UiCheckHelper.findPromptInputField(elements) != null) return false;
        for (UiElementInfo e : elements) {
            if (e != null && !e.editable && e.top <= 420
                && (exact(e, VERIFIED_DETAIL_TOOLBAR) && isVisual(e) || exact(e, "FLOW_VIDEO_MODEL") || "FLOW_VIDEO_MODEL".equals(navigationLabel(e.text))
                    || "FLOW_VIDEO_MODEL".equals(navigationLabel(e.contentDesc)))) return true;
        }
        return false;
    }

    /** Prefer the single visually confirmed detail-toolbar ellipsis over generic text matching. */
    static UiElementInfo detailMoreAction(List<UiElementInfo> elements) {
        if (!isVideoDetail(elements) || isVideoMenu(elements) || isDownloadDialog(elements)
            || FlowGenerationFailure.isFailed(elements)) return null;
        UiElementInfo verified=null;
        for(UiElementInfo e:elements) if(e!=null && e.enabled && !e.editable && isVisual(e)
            && exact(e,"More options") && e.right>e.left && e.bottom>e.top && e.top<420) {
            if(verified!=null && !overlap(verified,e)) return null;
            verified=e;
        }
        if(verified!=null) return verified;
        int width=0,height=0;
        for(UiElementInfo e:elements) if(e!=null){width=Math.max(width,e.right);height=Math.max(height,e.bottom);}
        UiElementInfo choice=null;
        for(UiElementInfo e:elements) {
            if(e==null || !e.enabled || e.editable || !e.clickable || e.scrollable
                || UiCheckHelper.isFlowProtectedSettingElement(e)) continue;
            String id=lower(e.viewId),desc=lower(e.contentDesc),label=lower(e.text);
            boolean named=desc.equals("more options") || desc.equals("more") || label.equals("more options")
                || id.contains("more_options") || id.contains("overflow") || id.contains("menu_more");
            int ew=e.right-e.left,eh=e.bottom-e.top;
            boolean topToolbar=width>=200 && height>=400 && e.left>=width*.78
                && e.top>=height*.025 && e.bottom<=height*.19 && ew>=width*.04 && ew<=width*.19
                && eh>=width*.04 && eh<=width*.19 && Math.abs(ew-eh)<=width*.055;
            boolean unlabeled=label.isEmpty() && desc.isEmpty() && topToolbar;
            if(!unlabeled && !(named && (topToolbar || ew<=0 || eh<=0))) continue;
            if(choice!=null && !overlap(choice,e)) return null;
            choice=e;
        }
        return choice;
    }

    static UiElementInfo exactDownload(List<UiElementInfo> elements) {
        return UiCheckHelper.findActionWithPriority(elements, "Download");
    }

    static boolean isNavigable(List<UiElementInfo> elements) {
        return FlowGenerationFailure.isFailed(elements) || isHome(elements) || isProjectLibrary(elements) || isVideoDetail(elements) || isVideoMenu(elements) || isDownloadDialog(elements)
            || UiCheckHelper.findUniqueVideoTile(elements) != null
            || UiCheckHelper.findFlowDownloadAction(elements) != null
            || UiCheckHelper.findMoreOptionsAction(elements) != null
            || UiCheckHelper.isGenerationStillInProgress(elements);
    }

    /** Retain native nodes and add only OCR labels not already represented at the same position. */
    static List<UiElementInfo> mergeVisual(List<UiElementInfo> original, List<UiElementInfo> visual) {
        List<UiElementInfo> out = new ArrayList<>();
        if (original != null) out.addAll(original);
        if (visual == null) return out;
        for (UiElementInfo v : visual) {
            boolean found = false;
            for (int index = 0; index < out.size(); index++) {
                UiElementInfo e = out.get(index);
                if (e == null || e.editable || !overlap(e, v)) continue;
                if (sameTitle(e.text, v.text) || sameTitle(e.contentDesc, v.text)
                    || (!dateLabel(e).isEmpty() && sameTitle(dateLabel(e), v.text))) {
                    if ((v.flowSelected && !e.flowSelected) || ("More options".equals(v.text) && isVisual(v))) out.set(index, v);
                    found = true; break;
                }
            }
            if (!found) out.add(v);
        }
        return out;
    }

    static final class ProjectChoice {
        final String title;
        final UiElementInfo node;
        ProjectChoice(String title, UiElementInfo node) {
            this.title = title;
            this.node = node;
        }
    }

    static boolean isHome(List<UiElementInfo> elements) {
        if (elements == null || UiCheckHelper.findPromptInputField(elements) != null) return false;
        boolean brand = false, projects = false, templates = false;
        List<String> dates = new ArrayList<>();
        for (UiElementInfo e : elements) {
            if (e == null || e.editable) continue;
            brand |= exact(e, "Google Flow");
            projects |= exact(e, "Projects") || lower(e.viewId).contains("projects_list");
            templates |= exact(e, "+ New") || exact(e, "Animate photo")
                || exact(e, "Edit video") || exact(e, "Edit photo");
            String date = dateLabel(e);
            if (!date.isEmpty() && !dates.contains(date)) dates.add(date);
        }
        return (brand && (projects || templates)) || (projects && (templates || dates.size() >= 2));
    }

    static String visibleProjectTitle(List<UiElementInfo> elements) {
        if (elements == null || isHome(elements)) return "";
        String best = "";
        for (UiElementInfo e : elements) {
            if (e == null || e.editable || e.top > 420 || e.bottom - e.top > 250) continue;
            String t = dateLabel(e);
            if (t.isEmpty()) continue;
            if (!best.isEmpty() && !sameTitle(best, t)) return "";
            best = t;
        }
        if (!best.isEmpty()) return best;
        for (UiElementInfo e : elements) {
            if (e != null && !e.editable && e.top <= 420
                && lower(e.viewId).contains("project_title") && !titleLabel(e).isEmpty()) return titleLabel(e);
        }
        return "";
    }

    static boolean matchesProjectHeader(List<UiElementInfo> elements, String title) {
        if (title == null || title.trim().isEmpty() || isHome(elements)) return false;
        for (UiElementInfo e : elements) {
            if (e != null && !e.editable && e.top <= 420
                && (e.bottom <= e.top || e.bottom - e.top < 250)
                && (sameTitle(e.text, title) || sameTitle(e.contentDesc, title)
                    || (!dateLabel(e).isEmpty() && sameTitle(dateLabel(e), title)))) return true;
        }
        return false;
    }

    static ProjectChoice findProject(List<UiElementInfo> elements, String generationTitle,
        String legacyTitle, long clickedAtMs) {
        if (!isHome(elements)) return null;

        // A title bound at Generate is authoritative only when its visible row is unique.
        if (generationTitle != null && !generationTitle.trim().isEmpty()) {
            return uniqueTitle(elements, generationTitle);
        }

        // Legacy data has no generation-bound title. A date-created project from the
        // same narrow time window is safer than a stale "active project" or latest row.
        if (clickedAtMs <= 0L) return null;
        List<ProjectChoice> candidates = new ArrayList<>();
        for (UiElementInfo e : elements) {
            if (e == null || e.editable || !e.enabled) continue;
            String t = dateLabel(e);
            if (t.isEmpty()) continue;
            long created = dateTitleMillis(t, clickedAtMs);
            if (created <= 0 || created > clickedAtMs + CLOCK_MARGIN_MS
                || clickedAtMs - created > LEGACY_PROJECT_WINDOW_MS) continue;
            addUnique(candidates, new ProjectChoice(t, e));
        }
        // Duplicates with the same title on distinct rows are ambiguous too.
        if (candidates.size() == 1) return candidates.get(0);
        // A legacy exact title may disambiguate time neighbors, but never choose a
        // project outside the generation window or silently pick the newest row.
        if (candidates.size() > 1 && legacyTitle != null && !legacyTitle.isEmpty()) {
            ProjectChoice match = null;
            for (ProjectChoice c : candidates) if (sameTitle(c.title, legacyTitle)) {
                if (match != null) return null;
                match = c;
            }
            return match;
        }
        return null;
    }

    private static ProjectChoice uniqueTitle(List<UiElementInfo> elements, String title) {
        List<ProjectChoice> candidates = new ArrayList<>();
        for (UiElementInfo e : elements) {
            if (e != null && !e.editable && e.enabled
                && (sameTitle(e.text, title) || sameTitle(e.contentDesc, title)
                    || (!dateLabel(e).isEmpty() && sameTitle(dateLabel(e), title)))) {
                addUnique(candidates, new ProjectChoice(title, e));
            }
        }
        return candidates.size() == 1 ? candidates.get(0) : null;
    }

    private static void addUnique(List<ProjectChoice> candidates, ProjectChoice choice) {
        for (int i = 0; i < candidates.size(); i++) {
            ProjectChoice prior = candidates.get(i);
            if (sameTitle(prior.title, choice.title) && overlap(prior.node, choice.node)) {
                if (choice.node.clickable && !prior.node.clickable) candidates.set(i, choice);
                return;
            }
        }
        candidates.add(choice);
    }

    static boolean isProjectLibrary(List<UiElementInfo> elements) {
        if (elements == null || isHome(elements) || UiCheckHelper.findPromptInputField(elements) != null) return false;
        UiElementInfo videos = videosTab(elements);
        if (videos == null) return false;
        // The real project has All / Images / Videos chips; do not mistake
        // the video result's top-right overflow for a project-library control.
        boolean all = false, images = false;
        for (UiElementInfo e : elements) {
            if (e == null) continue;
            all |= exact(e, "All");
            images |= exact(e, "Images");
        }
        return all || images || UiCheckHelper.isProjectWithAssetsScreen(elements);
    }

    static UiElementInfo videosTab(List<UiElementInfo> elements) {
        return UiCheckHelper.findActionWithPriority(elements, "Videos", "videos_tab", "tab_videos");
    }

    static boolean videosTabSelected(List<UiElementInfo> elements) {
        UiElementInfo tab = videosTab(elements);
        if (tab == null) return false;
        for (UiElementInfo e : elements) {
            if (e == null || (!exact(e, "Videos") && !overlap(tab, e))) continue;
            String state = lower(e.flowControlState);
            String desc = lower(e.contentDesc);
            if (e.flowSelected || e.flowChecked || state.equals("selected") || state.equals("checked")
                || desc.equals("videos, selected") || desc.equals("videos selected")) return true;
        }
        return false;
    }

    /** A single unlabeled wide/tall card is usable only in a confirmed video-only filter. */
    static UiElementInfo uniqueVideoTile(List<UiElementInfo> elements, boolean confirmedVideoFilter) {
        if (isHome(elements)) return null;
        UiElementInfo visualTile = null;
        if (isProjectLibrary(elements)) for (UiElementInfo e : elements) {
            if (isVisual(e) && exact(e, "Verified video play badge")) {
                if (visualTile != null && !overlap(visualTile, e)) return null;
                visualTile = e;
            }
        }
        if (hasLabel(elements, "Ambiguous video play badges")) return null;
        if (visualTile != null) return visualTile;
        UiElementInfo explicit = UiCheckHelper.findUniqueVideoTile(elements);
        if (explicit != null) return explicit;
        if (!confirmedVideoFilter && !videosTabSelected(elements)) return null;
        UiElementInfo tab = videosTab(elements);
        if (tab == null || tab.bottom <= tab.top) return null;
        int right = 0, bottom = 0;
        for (UiElementInfo e : elements) if (e != null) {
            right = Math.max(right, e.right);
            bottom = Math.max(bottom, e.bottom);
        }
        if (right <= 0 || bottom <= 0) return null;
        List<UiElementInfo> cards = new ArrayList<>();
        for (UiElementInfo e : elements) {
            if (e == null || !e.enabled || !e.clickable || e.editable || e.scrollable
                || UiCheckHelper.isFlowProtectedSettingElement(e)) continue;
            int w = e.right - e.left, h = e.bottom - e.top;
            if (e.top < tab.bottom || e.bottom > bottom * .90 || w < right * .22
                || w > right * .97 || h < right * .16 || h > bottom * .72) continue;
            String cls = lower(e.className);
            String identity = lower(e.viewId + " " + e.contentDesc + " " + e.text);
            if (identity.contains("download") || identity.contains("more") || identity.contains("create")
                || identity.contains("upload") || identity.contains("search") || identity.contains("image")
                || identity.contains("project") || identity.contains("settings")) continue;
            if (!(cls.contains("imageview") || cls.contains("view") || cls.contains("layout")
                || cls.contains("card"))) continue;
            boolean duplicate = false;
            for (UiElementInfo prior : cards) if (overlap(prior, e)) { duplicate = true; break; }
            if (!duplicate) cards.add(e);
        }
        return cards.size() == 1 ? cards.get(0) : null;
    }

    static UiElementInfo newDownloadConfirmation(List<UiElementInfo> elements, UiElementInfo prior) {
        if (isHome(elements) || isProjectLibrary(elements)) return null;
        UiElementInfo next = UiCheckHelper.findActionWithPriority(elements, "Download", "download_confirm", "confirm_download");
        if (next == null || prior == null) return null;
        boolean samePosition = next.left == prior.left && next.top == prior.top
            && next.right == prior.right && next.bottom == prior.bottom;
        return samePosition && next.viewId.equals(prior.viewId) ? null : next;
    }

    private static boolean overlap(UiElementInfo a, UiElementInfo b) {
        return a != null && b != null && a.left < b.right && b.left < a.right
            && a.top < b.bottom && b.top < a.bottom;
    }

    private static String titleLabel(UiElementInfo e) {
        String text = e.text == null ? "" : e.text.trim();
        return !text.isEmpty() ? text : (e.contentDesc == null ? "" : e.contentDesc.trim());
    }

    private static boolean exact(UiElementInfo e, String s) {
        return sameTitle(e.text, s) || sameTitle(e.contentDesc, s);
    }

    private static boolean sameTitle(String a, String b) {
        return normalize(a).equalsIgnoreCase(normalize(b));
    }

    private static String normalize(String s) {
        return s == null ? "" : s.replace('\u00a0', ' ').replace('\u202f', ' ')
            .replace('\u2007', ' ').replaceAll("\\s+", " ").trim();
    }

    private static String lower(String s) {
        return s == null ? "" : s.trim().toLowerCase(Locale.ROOT);
    }

    private static boolean isDateTitle(String s) {
        return !extractDateTitle(s).isEmpty();
    }

    static long dateTitleMillis(String title, long reference) {
        if (!isDateTitle(title) || reference <= 0L) return 0L;
        Calendar cal = Calendar.getInstance();
        cal.setTimeInMillis(reference);
        int year = cal.get(Calendar.YEAR);
        long best = 0L;
        for (int candidateYear = year - 1; candidateYear <= year + 1; candidateYear++) {
            SimpleDateFormat format = new SimpleDateFormat("MMM d, h:mm a yyyy", Locale.US);
            format.setLenient(false);
            String input = extractDateTitle(title) + " " + candidateYear;
            ParsePosition position = new ParsePosition(0);
            Date parsed = format.parse(input, position);
            if (parsed == null || position.getIndex() != input.length()) continue;
            long value = parsed.getTime();
            if (best == 0L || Math.abs(value - reference) < Math.abs(best - reference)) best = value;
        }
        return best;
    }
}
