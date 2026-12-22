package com.jarvis.ai;
import org.junit.Test;
import static org.junit.Assert.*;
public class WhatsAppCloneHeaderOcrTest {
    @Test public void exactToolbarIdentityNotArbitraryChatText() {
        assertTrue(WhatsAppCloneHeaderOcr.isExactMetaTitle("Meta AI"));
        assertTrue(WhatsAppCloneHeaderOcr.isExactMetaTitle("  META  AI  "));
        assertTrue(WhatsAppCloneHeaderOcr.isExactMetaTitle("Meta AI Today"));
        assertFalse(WhatsAppCloneHeaderOcr.isExactMetaTitle("Ask Meta AI"));
        assertFalse(WhatsAppCloneHeaderOcr.isExactMetaTitle("My chat with Meta AI"));
        assertFalse(WhatsAppCloneHeaderOcr.isExactMetaTitle("Meta Aisha"));
        assertFalse(WhatsAppCloneHeaderOcr.isOcrTitleWithDate("Meta Al",false));
        assertTrue(WhatsAppCloneHeaderOcr.isOcrTitleWithDate("Meta Al",true));
    }
}
