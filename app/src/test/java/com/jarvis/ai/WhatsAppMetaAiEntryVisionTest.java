package com.jarvis.ai;

import org.junit.Test;
import static org.junit.Assert.*;

public class WhatsAppMetaAiEntryVisionTest {
    // Sanitized binary glyph mask sampled from the user's screen recording.
    // No contact names, chats, phone numbers or other screen pixels retained.
    private static final String[] GLYPH = {
        "...........##..............",".........######............",".........######............",
        ".........#######...........","..........#######..####....","...######.#######.#####....",
        ".########..############....",".#########..####.######....",".#########.......######....",
        "..#######........######....",".....##..........######....","..................###......",
        "...####....................",".######.............######.",".######............########",
        ".######............#######.",".#####............#######..","#####..............######..",
        ".####..##..........###.....",".......###.................",".......####..####..........",
        ".......####..######........",".......####..######........",".......####....######......",
        ".......####....####........",".......####................","..........................."
    };

    private static int fixture(int x,int y,int cx,int cy,boolean flower,boolean green,boolean solid) {
        if (green && Math.abs(x-cx)<=23 && y>=cy+50 && y<=cy+98) return 0xff21c163;
        int a=x-cx+13,b=y-cy+13;
        if(a>=0 && a<27 && b>=0 && b<27 && (solid || (flower&&GLYPH[b].charAt(a)=='#'))) return 0xffaa33ee;
        return 0xff1f272b;
    }

    @Test public void recordingGlyphMatchesAtMobileResolution() {
        WhatsAppMetaAiEntryVision.Hit h=WhatsAppMetaAiEntryVision.find(
            (x,y)->fixture(x/2,y/2,484,899,true,true,false),1080,2400);
        assertNotNull(h); assertEquals(968,h.x,5);assertEquals(1798,h.y,5);
    }
    @Test public void shiftedIconUsesDetectedPositionNotFixedCoordinates() {
        WhatsAppMetaAiEntryVision.Hit h=WhatsAppMetaAiEntryVision.find(
            (x,y)->fixture(x,y,492,871,true,true,false),540,1200);
        assertNotNull(h);assertEquals(492,h.x,3);assertEquals(871,h.y,3);
    }
    @Test public void noGreenAnchorNoTap() {
        assertNull(WhatsAppMetaAiEntryVision.find((x,y)->fixture(x,y,484,899,true,false,false),540,1200));
    }
    @Test public void solidPurpleDecoyNoTap() {
        assertNull(WhatsAppMetaAiEntryVision.find((x,y)->fixture(x,y,484,899,false,true,true),540,1200));
    }
    @Test public void greenComposeOnlyNoTap() {
        assertNull(WhatsAppMetaAiEntryVision.find((x,y)->fixture(x,y,484,899,false,true,false),540,1200));
    }
    @Test public void repeatedScreensMustAgree() {
        var a=new WhatsAppMetaAiEntryVision.Hit(968,1798,1080,2400);
        assertTrue(a.agrees(new WhatsAppMetaAiEntryVision.Hit(970,1800,1080,2400)));
        assertFalse(a.agrees(new WhatsAppMetaAiEntryVision.Hit(968,1815,1080,2400)));
        assertFalse(a.agrees(new WhatsAppMetaAiEntryVision.Hit(484,899,540,1200)));
        assertFalse(a.agrees(null));
    }
    @Test public void windowCaptureMapsCroppedSystemBarsToExactDisplayCoordinates() {
        var h=WhatsAppMetaAiEntryVision.findInWindow(
            (x,y)->fixture(x/2,(y+90)/2,484,899,true,true,false),
            1080,2190,1080,2400,0,90,1080,2280);
        assertNotNull(h); assertEquals(968,h.x,5); assertEquals(1798,h.y,5);
        assertEquals(1080,h.width); assertEquals(2400,h.height);
    }
    @Test public void unsafeGeometryIsRejectedBeforePixelReads() {
        WhatsAppMetaAiEntryVision.Pixels never=(x,y)->{throw new AssertionError("unexpected pixel read");};
        assertNull(WhatsAppMetaAiEntryVision.findInWindow(never,540,1095,1080,2400,0,90,1080,2280));
        assertNull(WhatsAppMetaAiEntryVision.findInWindow(never,540,1200,1080,2400,540,0,1080,1200));
        assertNull(WhatsAppMetaAiEntryVision.findInWindow(never,1080,2400,1080,2400,0,90,1080,2280));
    }
    @Test public void alternateCaptureDoesNotBypassExplicitDenial() {
        for(String code:new String[]{"1","3","4"}) assertTrue(WhatsAppMetaAiEntryVision.mayTryAlternateCapture("Android screenshot errorCode="+code));
        assertTrue(WhatsAppMetaAiEntryVision.mayTryAlternateCapture("Android screenshot callback timeout"));
        for(String code:new String[]{"2","5","6","30"}) assertFalse(WhatsAppMetaAiEntryVision.mayTryAlternateCapture("Android screenshot errorCode="+code));
        assertFalse(WhatsAppMetaAiEntryVision.mayTryAlternateCapture("request cancelled"));
        assertFalse(WhatsAppMetaAiEntryVision.mayTryAlternateCapture("request failed: SecurityException"));
        assertFalse(WhatsAppMetaAiEntryVision.mayTryAlternateCapture(null));
    }
}
