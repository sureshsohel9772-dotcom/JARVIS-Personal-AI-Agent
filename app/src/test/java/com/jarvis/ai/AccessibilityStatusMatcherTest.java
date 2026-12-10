package com.jarvis.ai;

import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class AccessibilityStatusMatcherTest {

    private static final String PKG = "com.jarvis.ai";
    private static final String FULL_CLS = "com.jarvis.ai.JarvisAccessibilityService";

    @Test
    public void matchesFullComponentName() {
        assertTrue(MainActivity.matchesEnabledServicesSetting(
            "com.jarvis.ai/com.jarvis.ai.JarvisAccessibilityService",
            PKG,
            FULL_CLS
        ));
    }

    @Test
    public void matchesShortComponentName() {
        assertTrue(MainActivity.matchesEnabledServicesSetting(
            "com.jarvis.ai/.JarvisAccessibilityService",
            PKG,
            FULL_CLS
        ));
    }

    @Test
    public void matchesInsideColonSeparatedList() {
        assertTrue(MainActivity.matchesEnabledServicesSetting(
            "com.other.app/.OtherService:com.jarvis.ai/.JarvisAccessibilityService:com.another/.Service",
            PKG,
            FULL_CLS
        ));
    }

    @Test
    public void returnsFalseForNullEmptyOrOtherPackages() {
        assertFalse(MainActivity.matchesEnabledServicesSetting(null, PKG, FULL_CLS));
        assertFalse(MainActivity.matchesEnabledServicesSetting("", PKG, FULL_CLS));
        assertFalse(MainActivity.matchesEnabledServicesSetting(
            "com.other.app/com.jarvis.ai.JarvisAccessibilityService",
            PKG,
            FULL_CLS
        ));
        assertFalse(MainActivity.matchesEnabledServicesSetting(
            "com.jarvis.ai/.OtherAccessibilityService",
            PKG,
            FULL_CLS
        ));
    }
}
