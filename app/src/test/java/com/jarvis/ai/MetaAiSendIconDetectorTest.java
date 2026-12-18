package com.jarvis.ai;

import org.junit.Test;
import static org.junit.Assert.*;

public class MetaAiSendIconDetectorTest {
    private static int pixel(int x, int y, boolean arrow) {
        int dx=x-970, dy=y-1360;
        if (dx*dx+dy*dy>45*45) return 0xffffffff;
        if (arrow && ((Math.abs(dx)<=2 && dy>=-20 && dy<=20)
            || (Math.abs(dx)<=20 && Math.abs(dy-(Math.abs(dx)-20))<=3))) return 0xffffffff;
        return 0xff1655db;
    }

    @Test public void findsBlueArrowOnlyInsideLiveComposerZone() {
        ChatGptSendIconDetector.Bounds hit = ChatGptSendIconDetector.findMeta(
            (x,y)->pixel(x,y,true), 1080, 2400, 810, 1080, 1080, 1560);
        assertNotNull(hit);
        assertTrue(hit.left<970 && hit.right>970 && hit.top<1360 && hit.bottom>1360);
        assertNull(ChatGptSendIconDetector.findMeta(
            (x,y)->pixel(x,y,false), 1080,2400,810,1080,1080,1560));
        assertNull(ChatGptSendIconDetector.findMeta(
            (x,y)->pixel(x,y,true), 1080,2400,810,200,1080,800));
        assertNull(ChatGptSendIconDetector.find(
            (x,y)->pixel(x,y,true), 1080,2400,810,1080,1080,1560));
    }
}
