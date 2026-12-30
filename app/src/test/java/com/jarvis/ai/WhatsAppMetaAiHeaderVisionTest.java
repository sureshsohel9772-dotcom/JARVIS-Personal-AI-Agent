package com.jarvis.ai;
import org.junit.Test;
import static org.junit.Assert.*;

public class WhatsAppMetaAiHeaderVisionTest {
    // Reconstructed normalized glyph geometry from the reported dark-theme
    // layout; no user chat screenshot or message data in the repository.
    private static final String[] BADGE={
        "...............","...............",".....?.B?......",
        "....dBBBBBB....","...BBBBBBBBB...","...BBBBBB.BB...",
        "...BBBBB..BB?..","...BB...dBBBB..","...BBB..BBBB...",
        "...BBBBBBBBB...","....BBBBBBB....",".....B?BB?d....",
        "...............","...............","..............."};
    private static int darkFixture(int x,int y,boolean logo,boolean badge,boolean solid){
        if(logo&&x>=53&&x<=66&&y>=45&&y<=62)return 0xffa630f5;
        if(badge&&x>=134&&x<=148&&y>=47&&y<=61){
            char c=BADGE[y-47].charAt(x-134);
            if(c=='B')return 0xff078df0;
            if(c=='?')return 0xff325976;
            if(c=='d')return 0xff355564;
            if(solid&&(x-141)*(x-141)+(y-54)*(y-54)<=25)return 0xff078df0;
        }
        return 0xff0b1015;
    }
    @Test public void actualDarkBadgePatternWithKeyboardAndFullDisplay(){
        assertTrue(WhatsAppMetaAiHeaderVision.matches((x,y)->darkFixture(x,y,true,true,false),360,800,0,0));
        assertTrue(WhatsAppMetaAiHeaderVision.matches((x,y)->darkFixture(x,y+25,true,true,false),360,460,0,25));
        assertTrue(WhatsAppMetaAiHeaderVision.matches((x,y)->darkFixture(x/3,y/3,true,true,false),1080,2400,0,0));
    }
    @Test public void rejectsMissingBadgeLogoAndWrongGeometry(){
        assertFalse(WhatsAppMetaAiHeaderVision.matches((x,y)->darkFixture(x,y,true,false,false),360,800,0,0));
        assertFalse(WhatsAppMetaAiHeaderVision.matches((x,y)->darkFixture(x,y,false,true,false),360,800,0,0));
        assertFalse(WhatsAppMetaAiHeaderVision.matches((x,y)->darkFixture(x,y,true,true,false),360,800,20,0));
    }
    @Test public void rejectsSolidBlueCircleInDarkHeader(){
        assertFalse(WhatsAppMetaAiHeaderVision.matches((x,y)->{
            if(x>=53&&x<=66&&y>=45&&y<=62)return 0xffa630f5;
            int dx=x-141,dy=y-54;
            return dx*dx+dy*dy<=25?0xff078df0:0xff0b1015;
        },360,800,0,0));
    }
    @Test public void preservesLightTheme(){
        assertTrue(WhatsAppMetaAiHeaderVision.matches((x,y)->{
            if(x>=53&&x<=66&&y>=45&&y<=62)return 0xffa630f5;
            int dx=x-141,dy=y-54;
            if(dx*dx+dy*dy<=31) {
                if(Math.abs(dx)<=1&&Math.abs(dy)<=1)return 0xffffffff;
                return 0xff138fe9;
            }
            return 0xffffffff;
        },360,800,0,0));
    }
}
