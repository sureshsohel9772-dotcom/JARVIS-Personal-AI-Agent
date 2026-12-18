package com.jarvis.ai;

import org.junit.Test;
import static org.junit.Assert.*;

public class ChatGptBottomIconDetectorTest {
    private static double distance(double x,double y,double ax,double ay,double bx,double by) {
        double dx=bx-ax,dy=by-ay;
        double t=Math.max(0,Math.min(1,((x-ax)*dx+(y-ay)*dy)/(dx*dx+dy*dy)));
        return Math.hypot(x-(ax+t*dx),y-(ay+t*dy));
    }
    private static ChatGptBottomIconDetector.Pixels screen(boolean down,boolean disk) {
        return (x,y)->{
            int cx=540,cy=1880;
            double yy=down ? y : 2*cy-y;
            if(distance(x,yy,cx,cy-20,cx,cy+20)<=3.2
                ||distance(x,yy,cx-19,cy+1,cx,cy+20)<=3.2
                ||distance(x,yy,cx+19,cy+1,cx,cy+20)<=3.2)return 0xff171717;
            if(disk && Math.hypot(x-cx,y-cy)<=54)return 0xffeeeeee;
            return 0xfffafafa;
        };
    }
    @Test public void findsFloatingDownArrowImmediatelyAboveComposer() {
        ChatGptSendIconDetector.Bounds b=ChatGptBottomIconDetector.find(screen(true,true),1080,2400,2010);
        assertNotNull(b);
        assertEquals(540,(b.left+b.right)/2,3);
        assertEquals(1880,(b.top+b.bottom)/2,3);
    }
    @Test public void rejectsUpArrowAndTextGlyphWithoutBacking() {
        assertNull(ChatGptBottomIconDetector.find(screen(false,true),1080,2400,2010));
        assertNull(ChatGptBottomIconDetector.find(screen(true,false),1080,2400,2010));
    }
}
