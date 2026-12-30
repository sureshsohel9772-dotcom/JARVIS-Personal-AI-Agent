package com.jarvis.ai;

import static org.junit.Assert.*;
import org.junit.Test;

public class WhatsAppCloneAccessProbeTest {
    @Test public void headerLabelsAreExactNotMessageText() {
        assertTrue(WhatsAppCloneAccessProbe.isMetaLabel("Meta AI"));
        assertTrue(WhatsAppCloneAccessProbe.isMetaLabel("Meta AI, verified"));
        assertTrue(WhatsAppCloneAccessProbe.isMetaLabel("Meta AI, verified badge"));
        assertTrue(WhatsAppCloneAccessProbe.isVerifiedLabel("Meta AI, verified business account"));
        assertFalse(WhatsAppCloneAccessProbe.isMetaLabel("Meta AI, not verified"));
        assertFalse(WhatsAppCloneAccessProbe.isMetaLabel("Ask Meta AI"));
        assertFalse(WhatsAppCloneAccessProbe.isMetaLabel("Open Meta AI"));
        assertFalse(WhatsAppCloneAccessProbe.isMetaLabel("My Meta AI chat"));
        assertFalse(WhatsAppCloneAccessProbe.isMetaLabel(null));
    }
    @Test public void badgeAndDownloadLabelsRejectAmbiguousActions() {
        assertTrue(WhatsAppCloneAccessProbe.isVerifiedLabel("Verified business account"));
        assertFalse(WhatsAppCloneAccessProbe.isVerifiedLabel("Not verified"));
        assertFalse(WhatsAppCloneAccessProbe.isVerifiedLabel("Unverified"));
        assertTrue(WhatsAppCloneAccessProbe.isDownloadLabel("Download image"));
        assertFalse(WhatsAppCloneAccessProbe.isDownloadLabel("Forward"));
        assertFalse(WhatsAppCloneAccessProbe.isDownloadLabel("Tap here to download messages"));
    }
    @Test public void whatsappNotAApprovedGenericTarget() {
        assertFalse(JarvisAccessibilityService.isApprovedTargetPackage("com.whatsapp", "com.facebook.stella", ""));
        assertFalse(JarvisAccessibilityService.isKnownTargetFilter("com.whatsapp", "com.facebook.stella", ""));
        assertFalse(JarvisAccessibilityService.matchesRequestedTarget("com.whatsapp", "meta_ai", "com.facebook.stella", ""));
    }
}
