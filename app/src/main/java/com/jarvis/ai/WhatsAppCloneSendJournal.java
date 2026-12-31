package com.jarvis.ai;

import java.util.Locale;

/** Durable Send journal: reserve only at dispatch, never repeat an uncertain accepted action. */
final class WhatsAppCloneSendJournal {
    static final String DISPATCH_STARTED = "DISPATCH_STARTED";
    static final String NOT_DISPATCHED = "NOT_DISPATCHED";
    static final String SUBMISSION_VERIFIED = "SUBMISSION_VERIFIED";
    enum Decision { NEW, KNOWN_NOT_DISPATCHED, LEGACY_WELCOME_RECOVERY, BLOCKED }

    private WhatsAppCloneSendJournal() {}

    static Decision decide(int scene, int recordedScene, String phase, int recoveredScene,
                           boolean stableVerifiedWelcomeDraft, boolean cloneLaunched) {
        if (scene <= 0) return Decision.BLOCKED;
        if (recordedScene != scene) return Decision.NEW;
        if (NOT_DISPATCHED.equals(phase)) return Decision.KNOWN_NOT_DISPATCHED;
        // Older builds could write the attempt before even reaching the pre-click checks.
        // One migration retry only, in a newly launched verified clone with the exact draft
        // and two independently verified, empty-history welcome snapshots. This is not
        // proof about other conversations; don't reuse it for a recorded accepted dispatch.
        if ((phase == null || phase.isEmpty()) && recoveredScene != scene
                && stableVerifiedWelcomeDraft && cloneLaunched) return Decision.LEGACY_WELCOME_RECOVERY;
        return Decision.BLOCKED;
    }

    static boolean definitelyNotDispatched(String result) {
        return "GESTURE_API_UNSUPPORTED".equals(result) || "STALE_CAPTURE".equals(result)
            || "SESSION_STOPPED".equals(result) || "WINDOW_CHANGED".equals(result)
            || "DISPLAY_UNAVAILABLE".equals(result) || "OUT_OF_BOUNDS".equals(result)
            || "GESTURE_DISPATCH_FAILED".equals(result) || "NODE_ACTION_REJECTED".equals(result);
    }

    static boolean sameDisplayPoint(int x, int y, int sourceWidth, int sourceHeight,
                                    int displayWidth, int displayHeight) {
        return sourceWidth == displayWidth && sourceHeight == displayHeight
            && x > 0 && y > 0 && x < displayWidth && y < displayHeight;
    }

    static boolean isWelcomeGreeting(String value) {
        if (value == null) return false;
        String s = value.trim().toLowerCase(Locale.ROOT);
        return s.matches("good (morning|afternoon|evening)(, .+)?")
            || s.matches("good (morning|afternoon|evening) .+");
    }

    static boolean isStrictWelcomeSuggestion(String value) {
        if (value == null) return false;
        String s = value.trim().toLowerCase(Locale.ROOT).replaceAll("\\s+", " ");
        return s.equals("i want new music to listen to")
            || s.equals("i want to write a message to a classmate")
            || s.equals("i want to feel less stressed")
            || s.equals("i need advice")
            || s.equals("i want to hear a joke")
            || s.equals("i want to find info about a topic");
    }

    static boolean strongWelcome(boolean greeting, int distinctSuggestions, boolean history,
                                 int outgoingCount, int imageCount, boolean scanComplete) {
        return scanComplete && greeting && distinctSuggestions >= 2 && !history
            && outgoingCount == 0 && imageCount == 0;
    }
}
