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
    private static int varied(int x,int y,int cx,int cy,double scale,int bg,int fg,int gc,int gap) {
        if(Math.abs(x-cx)<=25 && y>=cy+gap && y<=cy+gap+45)return gc;
        int a=(int)Math.round((x-cx)/scale)+13,b=(int)Math.round((y-cy)/scale)+13;
        if(a>=0&&a<27&&b>=0&&b<27&&GLYPH[b].charAt(a)=='#')return fg;
        return bg;
    }
    @Test public void lightThemeAndDifferentDensity() {
        var i=WhatsAppMetaAiEntryVision.inspect((x,y)->varied(x,y,489,879,1.4,0xffe3e8eb,0xff6355ce,0xff168c49,58),540,1200);
        assertNotNull(i.hit);assertEquals(489,i.hit.x,5);assertEquals(879,i.hit.y,5);
    }
    @Test public void smallerDimmedIconWithCompactSpacing() {
        var i=WhatsAppMetaAiEntryVision.inspect((x,y)->varied(x,y,477,960,.78,0xff252b2d,0xff65378f,0xff177a40,33),540,1200);
        assertNotNull(i.hit);assertEquals(477,i.hit.x,5);assertEquals(960,i.hit.y,5);
    }
    @Test public void blankCaptureIsNotAControl() {
        var i=WhatsAppMetaAiEntryVision.inspect((x,y)->0xff000000,1080,2400);
        assertNull(i.hit);assertTrue(i.detail.startsWith("FLAT_OR_BLANK_CAPTURE"));
    }
    @Test public void greenAndPurpleSolidDecoyNeverQualifies() {
        var i=WhatsAppMetaAiEntryVision.inspect((x,y)->fixture(x,y,484,899,false,true,true),540,1200);
        assertNull(i.hit);
    }
    @Test public void distinctMatchingControlsAreAmbiguous() {
        var i=WhatsAppMetaAiEntryVision.inspect((x,y)->y<900?varied(x,y,484,735,1.0,0xff20272b,0xffaa33ee,0xff21c163,50)
            :varied(x,y,484,920,1.0,0xff20272b,0xffaa33ee,0xff21c163,50),540,1200);
        assertNull(i.hit);assertTrue(i.detail.startsWith("AMBIGUOUS"));
    }
}
