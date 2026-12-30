package com.jarvis.ai;
import java.util.Arrays;
import java.util.List;
import org.junit.Test;
import static org.junit.Assert.*;

public class WhatsAppSubmittedTurnTest {
    private static final String COMMON=("Create a professional text-free editorial infographic with a white background and fixed 16:9 landscape. ").repeat(4);
    private static final String PREFIX=COMMON+" First cell: introduce the FOURTH communication technique with four clearly visible fingers and a friendly instructor. Keep the second cell about improving body language.";
    private static final String EXPECTED=PREFIX+" Use a blank background, precise spacing, and no text.";
    private static final List<String> SCENES=Arrays.asList(COMMON+" Another scene about speaking clearly.",EXPECTED,COMMON+" A scene about eye contact.");
    @Test public void collapsedExactUniquePrefixAccepted(){
        assertTrue(WhatsAppSubmittedTurn.matches(EXPECTED,PREFIX+"... Read more",false,SCENES));
        assertTrue(WhatsAppSubmittedTurn.matches(EXPECTED,PREFIX+"…",false,SCENES));
        assertTrue(WhatsAppSubmittedTurn.matches(EXPECTED,PREFIX,true,SCENES));
        assertTrue(WhatsAppSubmittedTurn.matches(EXPECTED,EXPECTED,false,SCENES));
        assertTrue(WhatsAppSubmittedTurn.matchesOcr(EXPECTED,PREFIX+"... Read more 7:06 pm",SCENES));
    }
    @Test public void sharedStyleAndUnverifiedTextRejected(){
        assertFalse(WhatsAppSubmittedTurn.matches(EXPECTED,COMMON.trim()+"...",false,SCENES));
        assertFalse(WhatsAppSubmittedTurn.matches(EXPECTED,PREFIX,false,SCENES));
        assertFalse(WhatsAppSubmittedTurn.matches(EXPECTED,PREFIX.replace("FOURTH","THIRD")+"...",false,SCENES));
        assertFalse(WhatsAppSubmittedTurn.matches(EXPECTED,PREFIX+"...",false,Arrays.asList(EXPECTED,PREFIX+" Other ending.")));
        assertFalse(WhatsAppSubmittedTurn.matches(EXPECTED,PREFIX+"...",false,null));
    }
    @Test public void recordedKeyboardGeometryAndBoundedScroll(){
        assertTrue(WhatsAppSubmittedTurn.keyboardAdjacent(1080,2400,1458,1469));
        assertFalse(WhatsAppSubmittedTurn.keyboardAdjacent(1080,2400,1458,Integer.MAX_VALUE));
        assertFalse(WhatsAppSubmittedTurn.keyboardAdjacent(1080,2400,2250,1469));
        assertFalse(WhatsAppSubmittedTurn.keyboardAdjacent(1080,2400,1458,0));
        assertTrue(WhatsAppSubmittedTurn.newerScrollDistance(1080,270,1234,1338)>0);
        assertEquals(0,WhatsAppSubmittedTurn.newerScrollDistance(1080,270,1234,2240));
        assertEquals(0,WhatsAppSubmittedTurn.newerScrollDistance(1080,270,300,400));
    }
    @Test public void whiteCardIsNotTheClippedStripOrKeyboard(){
        int w=1080,h=2400;
        WhatsAppImageCardBounds.Pixels p=(x,y)->{
            if(y>=1469)return 0xffeeeeee;
            if(x>=56&&x<1024&&y>=1274&&y<1818)return 0xffffffff;
            return 0xff0b1115;
        };
        assertNull(WhatsAppImageCardBounds.find(p,w,h,1237,1338));
        assertNull(WhatsAppImageCardBounds.find(p,w,h,1237,1600));
        WhatsAppImageCardBounds.Pixels full=(x,y)-> x>=56&&x<1024&&y>=1274&&y<1818?0xffffffff:0xff0b1115;
        WhatsAppImageCardBounds.Bounds b=WhatsAppImageCardBounds.find(full,w,h,1237,2240);
        assertNotNull(b);
        assertTrue(Math.abs(b.left-56)<=6&&Math.abs(b.top-1274)<=6);
        assertTrue(Math.abs(b.right-1024)<=6&&Math.abs(b.bottom-1818)<=6);
    }
    @Test public void onlyCompleteRightGreenOutgoingBubbleIsLocated(){
        int w=1080,h=2400;
        WhatsAppSubmittedTurnVision.Pixels p=(x,y)->x>=138&&x<1038&&y>=340&&y<1234?0xff164d37:0xff0b1115;
        WhatsAppSubmittedTurnVision.Bounds b=WhatsAppSubmittedTurnVision.find(p,w,h,235,1338);
        assertNotNull(b);
        assertTrue(Math.abs(b.left-138)<=6&&Math.abs(b.top-340)<=6&&Math.abs(b.bottom-1234)<=6);
        assertNull(WhatsAppSubmittedTurnVision.find(p,w,h,500,1338));
        assertNull(WhatsAppSubmittedTurnVision.find((x,y)->0xff0b1115,w,h,235,1338));
    }
}
