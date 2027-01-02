package com.jarvis.ai;

import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Offline, scene-adaptive instrumental layer. Never changes the video clock or narration. */
final class SceneBackgroundMusic {
    static final String MODE = "SCENE_ADAPTIVE_V1";
    static final int VOLUME_PERCENT = 8;
    static final int SOURCE_RATE = 22050;
    static final long CROSSFADE_MS = 650;
    static final long EDGE_FADE_MS = 800;
    private static final int LOOP_SEAM = SOURCE_RATE * 3 / 4;

    enum Mood {
        FOCUS("focus", "सीखना, समझना, explain, education, knowledge, सीखें, जानकारी, सीख, अभ्यास, पढ़ाई, अध्ययन, how to, tutorial, steps, तरीका"),
        UPLIFT("uplift", "सफलता, सफल, सपना, मेहनत, हिम्मत, प्रेरणा, लक्ष्य, आगे बढ़, जीत, आत्मविश्वास, विश्वास रख, कोशिश, success, motivate, motivation, achievement, inspire, confidence, goals, persevere"),
        REFLECT("reflect", "दुख, दर्द, अकेला, अकेलेपन, पछतावा, आँसू, आंसू, उदास, भावुक, खो दिया, यादें, regret, sad, loneliness, grief, emotional, reflect, empathy, सहानुभूति, सम्मान, रिश्ते"),
        BUSINESS("business", "बिजनेस, बिज़नेस, व्यापार, ग्राहक, कमाई, मुनाफा, निवेश, कंपनी, बिक्री, बाजार, नौकरी, व्यवसाय, प्रोडक्ट, उद्यम, business, startup, revenue, profit, sales, customer, investment, market, career, corporate"),
        TENSION("tension", "मुश्किल, समस्या, गलती, खतरा, डर, नुकसान, संकट, असफल, चुनौती, तनाव, गुस्सा, सावधान, बहस, problem, risk, mistake, failure, challenge, warning, fear, difficult, disagreement, conflict");

        final String asset;
        final String[] terms;
        Mood(String asset, String terms) {
            this.asset = asset;
            this.terms = terms.split(", ");
        }
    }

    static final class Segment {
        final int sceneNumber;
        final long startMs, endMs;
        final Mood mood;
        Segment(int number, long start, long end, Mood mood) {
            this.sceneNumber = number;
            this.startMs = start;
            this.endMs = end;
            this.mood = mood;
        }
    }

    private SceneBackgroundMusic() {}

    // Exact scene text is classified first; the full script supplies a fallback for neutral scenes.
    // Use one score per distinct cue, not per repeated word. Scene-level negative/emotional cues
    // take priority over topical business vocabulary; explicit positive cues beat generic terms.
    private static Mood classify(String text, Mood fallback, boolean scene) {
        String value = text == null ? "" : text.toLowerCase(Locale.ROOT);
        int best = 0;
        Mood selected = fallback;
        for (Mood mood : Mood.values()) {
            int score = 0;
            for (String term : mood.terms) {
                if (value.contains(term)) score++;
            }
            if (scene && score > 0 && (mood == Mood.REFLECT || mood == Mood.TENSION)) score += 2;
            if (score > best || (score == best && score > 0 && mood == fallback)) {
                best = score;
                selected = mood;
            }
        }
        return selected;
    }

    static List<Segment> select(LocalFinalEditPlan plan, List<String> scripts, List<String> subjectScripts) {
        if (plan == null || scripts == null || scripts.isEmpty() || scripts.size() != plan.scenes.size()) {
            return Collections.emptyList();
        }
        StringBuilder subject = new StringBuilder();
        for (String text : subjectScripts == null || subjectScripts.isEmpty() ? scripts : subjectScripts) {
            if (text != null) subject.append(text).append(' ');
        }
        Mood fallback = classify(subject.toString(), Mood.FOCUS, false);
        List<Segment> segments = new ArrayList<>(scripts.size());
        for (int i = 0; i < scripts.size(); i++) {
            LocalFinalEditPlan.Scene scene = plan.scenes.get(i);
            segments.add(new Segment(scene.number, scene.start, scene.end, classify(scripts.get(i), fallback, true)));
        }
        return Collections.unmodifiableList(segments);
    }

    static final class Mix {
        private final List<Segment> segments;
        private final Map<Mood, short[]> tracks;
        private final int rate;
        private final long totalFrames;
        private final long[] starts, ends;
        private final String initialStatus;
        private int index;
        private boolean added;

        Mix(List<Segment> segments, Map<Mood, short[]> tracks, int rate, long totalFrames, String status) {
            this.segments = segments;
            this.tracks = new EnumMap<>(Mood.class);
            this.tracks.putAll(tracks);
            this.rate = Math.max(1, rate);
            this.totalFrames = Math.max(0, totalFrames);
            this.initialStatus = status;
            starts = new long[segments.size()];
            ends = new long[segments.size()];
            for (int i = 0; i < segments.size(); i++) {
                starts[i] = Math.round(segments.get(i).startMs * this.rate / 1000.0);
                ends[i] = Math.round(segments.get(i).endMs * this.rate / 1000.0);
            }
        }

        static Mix silent(String status) {
            return new Mix(Collections.emptyList(), Collections.emptyMap(), 1, 0, status);
        }

        List<Segment> segments() { return segments; }
        boolean applied() { return added; }
        String status() { return added ? "MIXED" : "READY".equals(initialStatus) ? "NO_AUDIBLE_MUSIC" : initialStatus; }

        /** A gap-free loop, with a short overlap at the repeat point. No per-frame allocations. */
        private double trackAt(Mood mood, double sourcePosition) {
            short[] data = tracks.get(mood);
            if (data == null || data.length < 2) return 0.0;
            int seam = Math.min(LOOP_SEAM, data.length / 4);
            int length = data.length - seam;
            double p = sourcePosition % length;
            int sample = (int) p;
            double frac = p - sample;
            double current = data[sample] + (data[sample + 1] - data[sample]) * frac;
            if (p < seam) {
                int tail = length + sample;
                double end = data[tail] + (data[Math.min(data.length - 1, tail + 1)] - data[tail]) * frac;
                double blend = p / seam;
                current = end * (1.0 - blend) + current * blend;
            }
            return current;
        }

        /** Called exactly once for each output PCM frame, always in forward order. */
        int sample(long frame) {
            if (segments.isEmpty() || frame < 0 || frame >= totalFrames) return 0;
            while (index + 1 < segments.size() && frame >= starts[index + 1]) index++;
            double source = (double) frame * SOURCE_RATE / rate;
            Mood current = segments.get(index).mood;
            double value = trackAt(current, source);
            if (index > 0 && segments.get(index - 1).mood != current) {
                long duration = Math.max(1, ends[index] - starts[index]);
                long fade = Math.max(1, Math.min(rate * CROSSFADE_MS / 1000, duration / 2));
                long elapsed = frame - starts[index];
                if (elapsed < fade) {
                    double a = Math.max(0.0, (double) elapsed / fade);
                    value = trackAt(segments.get(index - 1).mood, source) * (1.0 - a) + value * a;
                }
            }
            long edge = Math.max(1, Math.min(rate * EDGE_FADE_MS / 1000, totalFrames / 2));
            double fade = Math.min(1.0, Math.min((double) frame / edge, (double) (totalFrames - 1 - frame) / edge));
            return (int) Math.round(value * fade * (VOLUME_PERCENT / 100.0));
        }

        /** Preserve the existing clipped VO+SFX sample; reduce only BGM if headroom is insufficient. */
        int addTo(int base, int music) {
            int delta = Math.max(-32768 - base, Math.min(32767 - base, music));
            if (delta != 0) added = true;
            return base + delta;
        }
    }
}
