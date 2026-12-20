package com.jarvis.ai;

import com.jarvis.ai.AutomationDriver.UiElementInfo;
import java.util.List;
import java.util.Locale;
import java.util.ArrayList;

/** Only the explicit 16:9 orientation is allowed to change; duration, model and output count remain untouched. */
final class FlowOutputQualityPolicy {
    private FlowOutputQualityPolicy() {}

    static final String LANDSCAPE = "LANDSCAPE_16_9";
    static final String PORTRAIT = "PORTRAIT_9_16";
    static final String UNKNOWN = "UNKNOWN";

    static String guardedPrompt(String savedPrompt) {
        return "NON-NEGOTIABLE IMAGE-TO-VIDEO RULES: 16:9 landscape. Treat the attached infographic as immutable finished artwork. "
            + "Reveal existing pixels using masks, wipes, opacity and layer translations; do NOT render, redraw, retype or morph any lettering. "
            + "Preserve every original Hindi/Devanagari glyph, spelling, word, number, punctuation, layout, color and dotted background exactly. "
            + "Each Hindi label and amount is a locked raster patch: reveal it whole by mask/opacity and hold it still; never animate letters or change any rupee, comma or lakh value. "
            + "Freeze the original clean near-white background and its existing tiny faint sparse dots (same count, spacing, size, position and opacity). "
            + "No additional dots, dense grid, dark stippling, paper grain, ghost labels or texture. Begin and end on this same blank background with artwork hidden. "
            + "No new text, substitutions, translations, captions, subtitles or logo. Keep the full artwork uncropped and undistorted. "
            + "Audio: only brief non-vocal sound effects synchronized to reveals; absolutely no human/synthetic voice, speech, narration, dialogue, singing, whispering, lip sync, vocalizations or background music. "
            + "Any people must keep their mouths closed. These constraints override conflicting motion instructions.\n\n"
            + (savedPrompt == null ? "" : savedPrompt)
            + "\n\nFINAL SOURCE-LOCK: scene instructions define motion only. Composite unchanged image patches; never repaint Hindi, amounts or background dots. No voice or music. Full 16:9 frame.";
    }

    static boolean isLandscape16By9(int width, int height) {
        // Allow only a one-pixel rounding difference for formats such as 854x480.
        return width > height && height > 0 && Math.abs((long) width * 9L - (long) height * 16L) <= 16L;
    }

    private static String lower(String value) {
        return value == null ? "" : value.trim().toLowerCase(Locale.ROOT);
    }

    private static String identity(UiElementInfo e) {
        return lower(e.viewId + " " + e.contentDesc + " " + e.text);
    }

    private static String ratioLabel(String raw) {
        String s = lower(raw).replaceAll("\\s*:\\s*", ":").replaceAll("\\s+", " ");
        // Exact option labels; selected suffixes are state only, never arbitrary prompt content.
        s = s.replaceFirst("(?:,? (?:not selected|selected|checked|unchecked))$", "").trim();
        if (s.equals("16:9") || s.equals("landscape") || s.equals("horizontal")
            || s.equals("landscape 16:9") || s.equals("16:9 landscape")
            || s.equals("landscape (16:9)") || s.equals("16:9 (landscape)")) return LANDSCAPE;
        if (s.equals("9:16") || s.equals("portrait") || s.equals("vertical")
            || s.equals("portrait 9:16") || s.equals("9:16 portrait")
            || s.equals("portrait (9:16)") || s.equals("9:16 (portrait)")) return PORTRAIT;
        return UNKNOWN;
    }

    /** OCR exact orientation words only, never arbitrary prompt text. */
    static String visualOrientationLabel(String raw) {
        String ratio = ratioLabel(raw);
        return LANDSCAPE.equals(ratio) ? "Landscape"
            : PORTRAIT.equals(ratio) ? "Portrait" : "";
    }

    static String optionRatio(UiElementInfo e) {
        if (e == null || e.editable || e.scrollable || UiCheckHelper.isDurationSelectorElement(e)) return UNKNOWN;
        String id = lower(e.viewId);
        if (id.matches(".*(?:aspect_ratio|orientation|aspect)[_/-](?:landscape|16_9|16x9)(?:_option|_button)?$")) return LANDSCAPE;
        if (id.matches(".*(?:aspect_ratio|orientation|aspect)[_/-](?:portrait|9_16|9x16)(?:_option|_button)?$")) return PORTRAIT;
        String descRatio = ratioLabel(e.contentDesc);
        return UNKNOWN.equals(descRatio) ? ratioLabel(e.text) : descRatio;
    }

    static boolean hasOrientationChoices(List<UiElementInfo> elements) {
        boolean landscape = false, portrait = false;
        for (UiElementInfo e : elements) {
            String ratio = optionRatio(e);
            landscape |= LANDSCAPE.equals(ratio);
            portrait |= PORTRAIT.equals(ratio);
        }
        return landscape && portrait;
    }

    static String readSelectedRatio(List<UiElementInfo> elements) {
        boolean landscape = false, portrait = false;
        boolean menuOpen = hasOrientationChoices(elements);
        for (UiElementInfo e : elements) {
            if (e == null || e.editable || UiCheckHelper.isDurationSelectorElement(e)) continue;
            String ratio = optionRatio(e);
            String id = identity(e);
            String state = lower(e.flowControlState);
            boolean selected = e.flowSelected || e.flowChecked
                || state.equals("selected") || state.equals("checked")
                || state.equals("on") || id.matches(".*(?:,| )selected$")
                && !id.endsWith("not selected");
            if (menuOpen && selected && !UNKNOWN.equals(ratio)) {
                landscape |= LANDSCAPE.equals(ratio);
                portrait |= PORTRAIT.equals(ratio);
            }
            if (!menuOpen) {
                // The compact composer chip can describe its current orientation.
                boolean summary = id.contains("aspect ratio") || id.contains("aspect_ratio")
                    || id.contains("orientation") || id.contains("veo") || id.contains("generation_settings")
                    || id.contains("creation_settings") || id.contains("video_settings");
                String info = (id + " " + state).replaceAll("\\s*:\\s*", ":");
                if (summary || selected) {
                    landscape |= info.matches(".*(?:\\b16:9\\b|\\blandscape\\b|\\b16_9\\b).*");
                    portrait |= info.matches(".*(?:\\b9:16\\b|\\bportrait\\b|\\b9_16\\b).*");
                }
                // A single exact clickable orientation chip while the menu is closed.
                if (e.clickable && !UNKNOWN.equals(ratio)) {
                    landscape |= LANDSCAPE.equals(ratio);
                    portrait |= PORTRAIT.equals(ratio);
                }
            }
        }
        return landscape == portrait ? UNKNOWN : (landscape ? LANDSCAPE : PORTRAIT);
    }

    static UiElementInfo findLandscapeOption(List<UiElementInfo> elements) {
        if (!hasOrientationChoices(elements)) return null;
        List<UiElementInfo> matches = new ArrayList<>();
        for (UiElementInfo e : elements) {
            if (e != null && e.enabled && LANDSCAPE.equals(optionRatio(e))) matches.add(e);
        }
        return uniqueControl(matches);
    }

    static UiElementInfo findSettingsTrigger(List<UiElementInfo> elements, UiElementInfo prompt) {
        if (prompt == null || hasOrientationChoices(elements)) return null;
        List<UiElementInfo> matches = new ArrayList<>();
        int bestRank = 0;
        for (UiElementInfo e : elements) {
            if (e == null || !e.enabled || e.editable || e.scrollable || UiCheckHelper.isDurationSelectorElement(e)) continue;
            String id = identity(e);
            int rank = id.contains("generation_settings") || id.contains("creation_settings")
                || id.contains("generation_options") || id.contains("video_settings") ? 3
                : id.contains("aspect_ratio_selector") || id.contains("orientation_selector")
                    || id.contains("model_selector") || lower(e.text).startsWith("veo ")
                    || lower(e.contentDesc).startsWith("veo ") ? 2
                : lower(e.text).equals("orientation") || lower(e.contentDesc).equals("aspect ratio")
                    || PORTRAIT.equals(optionRatio(e)) ? 1 : 0;
            if (rank == 0 || rank < bestRank) continue;
            if (e.bottom > e.top && prompt.bottom > prompt.top) {
                int h = e.bottom - e.top;
                if (e.top < prompt.top - 100 || e.top > prompt.bottom + Math.max(260, h * 3)) continue;
            }
            if (rank > bestRank) {
                matches.clear();
                bestRank = rank;
            }
            matches.add(e);
        }
        return uniqueControl(matches);
    }

    // Only a live, uniquely identified compact settings chip near the prompt can
    // receive a touch fallback; never use the neighboring Generate/media buttons.
    static boolean safeSettingsTouch(List<UiElementInfo> elements, UiElementInfo chip, UiElementInfo prompt) {
        if (chip == null || prompt == null || hasOrientationChoices(elements)
            || chip.right <= chip.left || chip.bottom <= chip.top || chip.editable || !chip.enabled) return false;
        String id = identity(chip);
        if (!(id.contains("generation_settings") || id.contains("creation_settings")
            || id.contains("generation_options") || id.contains("video_settings")
            || id.contains("aspect_ratio_selector") || id.contains("orientation_selector")
            || id.contains("veo") || PORTRAIT.equals(optionRatio(chip)))) return false;
        UiElementInfo generate = UiCheckHelper.findFlowGenerateButtonLookup(elements, prompt).button;
        if (containsCenter(generate, chip)) return false;
        for (UiElementInfo e : elements) {
            if (e == chip || !containsCenter(e, chip)) continue;
            String name = identity(e);
            if (UiCheckHelper.isDurationSelectorElement(e) || name.contains("add media")
                || name.contains("remove media") || name.matches(".*\\bout_[0-9].*")) return false;
        }
        return true;
    }

    static boolean safeLandscapeTouch(List<UiElementInfo> elements, UiElementInfo landscape) {
        if (landscape == null || !landscape.enabled || landscape.right <= landscape.left
            || landscape.bottom <= landscape.top || !LANDSCAPE.equals(optionRatio(landscape))
            || !hasOrientationChoices(elements)) return false;
        for (UiElementInfo e : elements) {
            if (e == landscape || !containsCenter(e, landscape)) continue;
            if (PORTRAIT.equals(optionRatio(e)) || UiCheckHelper.isDurationSelectorElement(e)) return false;
        }
        return true;
    }

    private static boolean containsCenter(UiElementInfo outer, UiElementInfo inner) {
        if (outer == null || inner == null) return false;
        int x = (inner.left + inner.right) / 2, y = (inner.top + inner.bottom) / 2;
        return outer.left <= x && x < outer.right && outer.top <= y && y < outer.bottom;
    }

    private static UiElementInfo uniqueControl(List<UiElementInfo> matches) {
        if (matches.isEmpty()) return null;
        UiElementInfo best = matches.get(0);
        for (UiElementInfo candidate : matches) {
            if (candidate == best) continue;
            boolean overlap = candidate.right > candidate.left && best.right > best.left
                && Math.min(candidate.right, best.right) > Math.max(candidate.left, best.left)
                && Math.min(candidate.bottom, best.bottom) > Math.max(candidate.top, best.top);
            if (!overlap) return null;
            if (candidate.clickable && !best.clickable) best = candidate;
        }
        return best;
    }
}
