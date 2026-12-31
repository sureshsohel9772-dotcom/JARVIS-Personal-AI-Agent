package com.jarvis.ai;

import org.junit.Test;
import static org.junit.Assert.*;
import static com.jarvis.ai.WhatsAppCloneSendJournal.*;

public class WhatsAppCloneV1549SendJournalRecoveryTest {
    @Test public void scene55RecordedScreenWelcomeDraftCanRecoverLegacyOnce() {
        String[] labels = {"I want new music to listen to", "I want to write a message to a classmate",
            "I want to feel less stressed", "I need advice"};
        int matches = 0;
        for (String label : labels) if (isStrictWelcomeSuggestion(label)) matches++;
        assertTrue(isWelcomeGreeting("Good evening, Ds"));
        assertTrue(strongWelcome(true, matches, false, 0, 0, true));
        assertEquals(Decision.LEGACY_WELCOME_RECOVERY, decide(55,55,"",0,true,true));
        assertEquals(Decision.BLOCKED, decide(55,55,"",55,true,true));
    }
    @Test public void currentSceneFreshAndNextSceneCannotInheritAttempt() {
        assertEquals(Decision.NEW, decide(56,55,DISPATCH_STARTED,55,false,false));
        assertEquals(Decision.NEW, decide(55,54,SUBMISSION_VERIFIED,54,false,false));
    }
    @Test public void anyUncertaintyRequiresVerifiedWelcomeOrBlocks() {
        assertEquals(Decision.BLOCKED, decide(55,55,"",0,false,true));
        assertEquals(Decision.BLOCKED, decide(55,55,"",0,true,false));
        assertEquals(Decision.BLOCKED, decide(55,55,DISPATCH_STARTED,0,true,true));
        assertEquals(Decision.BLOCKED, decide(55,55,SUBMISSION_VERIFIED,0,true,true));
        assertEquals(Decision.BLOCKED, decide(55,55,"OTHER",0,true,true));
    }
    @Test public void onlyKnownNoDispatchPermitsFreshResume() {
        for (String r : new String[]{"STALE_CAPTURE","SESSION_STOPPED","WINDOW_CHANGED","DISPLAY_UNAVAILABLE",
            "OUT_OF_BOUNDS","GESTURE_DISPATCH_FAILED","GESTURE_API_UNSUPPORTED","NODE_ACTION_REJECTED"}) {
            assertTrue(r, definitelyNotDispatched(r));
        }
        for (String r : new String[]{"GESTURE_COMPLETED","GESTURE_CANCELLED","GESTURE_CALLBACK_TIMEOUT",
            "GESTURE_INTERRUPTED","GESTURE_EXCEPTION_RuntimeException","NODE_ACTION_ACCEPTED","","TIMEOUT"}) {
            assertFalse(r, definitelyNotDispatched(r));
        }
        assertEquals(Decision.KNOWN_NOT_DISPATCHED, decide(55,55,NOT_DISPATCHED,55,false,false));
    }
    @Test public void welcomeRejectsHistoryImageIncompleteHierarchyOrGenericPrompt() {
        assertFalse(strongWelcome(true,4,true,0,0,true));
        assertFalse(strongWelcome(true,4,false,1,0,true));
        assertFalse(strongWelcome(true,4,false,0,1,true));
        assertFalse(strongWelcome(true,4,false,0,0,false));
        assertFalse(strongWelcome(true,1,false,0,0,true));
        assertFalse(strongWelcome(false,4,false,0,0,true));
        assertFalse(isStrictWelcomeSuggestion("I need advice about my taxes"));
        assertFalse(isWelcomeGreeting("Hello"));
    }
    @Test public void screenshotPointUsesPhysicalPixelsWithoutInsetScaling() {
        // Scene 55 diagnostics: [937,2147][1057,2267] in 1080x2400.
        assertTrue(sameDisplayPoint(997,2207,1080,2400,1080,2400));
        assertFalse(sameDisplayPoint(997,2207,1080,2400,1080,2240));
        assertFalse(sameDisplayPoint(997,2207,1080,2400,2400,1080));
        assertFalse(sameDisplayPoint(1080,2207,1080,2400,1080,2400));
    }
}
