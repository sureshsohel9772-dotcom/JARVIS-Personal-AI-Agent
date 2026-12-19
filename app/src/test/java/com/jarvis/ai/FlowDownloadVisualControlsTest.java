package com.jarvis.ai;

import static org.junit.Assert.*;
import org.junit.Test;
import java.util.Arrays;
import java.util.List;

public class FlowDownloadVisualControlsTest {
    private static final int W=1080,H=2400;
    private static final int WHITE=0xfff1f1f1, DARK=0xff101010, GRAY=0xffa0a0a0;
    private static void disc(int[] pixels,int x,int y,int r,int color) {
        for(int dy=-r;dy<=r;dy++) for(int dx=-r;dx<=r;dx++)
            if(dx*dx+dy*dy<=r*r) pixels[(y+dy)*W+x+dx]=color;
    }
    private static void badge(int[] p,int x,int y) {
        disc(p,x,y,21,WHITE);
        for(int dy=-7;dy<=7;dy++) for(int dx=-4;dx<=7-Math.abs(dy);dx++) p[(y+dy)*W+x+dx]=GRAY;
    }
    @Test public void identifiesSinglePlayBadgeButRejectsAmbiguousGrid() {
        int[] p=new int[W*H]; Arrays.fill(p,GRAY);
        badge(p,45,469);
        List<int[]> hits=FlowDownloadVisualControls.playBadges((x,y)->p[y*W+x],W,H,365);
        assertEquals(1,hits.size());
        assertTrue(Math.abs(hits.get(0)[0]-45)<=12);
        assertTrue(Math.abs(hits.get(0)[1]-469)<=12);
        badge(p,585,469);
        assertEquals(2,FlowDownloadVisualControls.playBadges((x,y)->p[y*W+x],W,H,365).size());
    }
    @Test public void verifiesOnlyThreeDotToolbarNotTwoDots() {
        int[] p=new int[W*H]; Arrays.fill(p,DARK);
        disc(p,960,169,5,WHITE); disc(p,960,184,5,WHITE);
        assertNull(FlowDownloadVisualControls.detailOverflow((x,y)->p[y*W+x],W,H,206,227));
        disc(p,960,199,5,WHITE);
        int[] hit=FlowDownloadVisualControls.detailOverflow((x,y)->p[y*W+x],W,H,206,227);
        assertNotNull(hit);
        assertTrue(Math.abs(hit[0]-960)<12);
        assertTrue(Math.abs(hit[1]-184)<12);
    }
    @Test public void canonicalizesRecordedDownloadDialogAndModelLabels() {
        assertEquals("FLOW_VIDEO_MODEL",FlowDownloadRecovery.navigationLabel("Veo 3.1 - Lite | 720p"));
        assertEquals("Choose a resolution to download",FlowDownloadRecovery.navigationLabel("Choose a resolution to download."));
        assertEquals("720p Original size",FlowDownloadRecovery.navigationLabel("720p Original size"));
        assertEquals("Media downloaded",FlowDownloadRecovery.navigationLabel("Media downloaded. Check your photo gallery or Files app."));
        assertEquals("",FlowDownloadRecovery.navigationLabel("Unrelated personal text"));
    }
}
