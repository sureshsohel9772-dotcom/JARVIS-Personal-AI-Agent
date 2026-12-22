package com.jarvis.ai;
import static org.junit.Assert.*;
import org.junit.Test;

public class WhatsAppViewerDownloadDetectorTest {
    private static final String[] GLYPH={
        "......#......","......#......","......#......","......#......","......#......",
        "...#..#..#...","...#######...","....#####....",".....###.....",
        "#.....#.....#","##..........#","#############","#############"
    };
    @Test public void uniqueGlyphInDarkLandscapeViewer() {
        final int[][] frame=new int[800][360];
        for(int y=299;y<=500;y++) java.util.Arrays.fill(frame[y],0xFFFFFFFF);
        for(int y=0;y<GLYPH.length;y++) for(int x=0;x<13;x++)
            if(GLYPH[y].charAt(x)=='#') frame[48+y][260+x]=0xFFFFFFFF;
        for(int y=49;y<=57;y++)for(int x=304;x<=312;x++)frame[y][x]=0xFFFFFFFF;
        for(int y:new int[]{49,54,59})for(int x=340;x<343;x++)frame[y][x]=0xFFFFFFFF;
        WhatsAppViewerDownloadDetector.Hit hit=WhatsAppViewerDownloadDetector.find((x,y)->frame[y][x],360,800);
        assertNotNull(hit);
        assertTrue(Math.abs(hit.x-266)<=4);
        assertTrue(Math.abs(hit.y-54)<=4);
        for(int y=48;y<=60;y++)for(int x=260;x<273;x++)frame[y][x]=0;
        assertNull(WhatsAppViewerDownloadDetector.find((x,y)->frame[y][x],360,800));
    }
    @Test public void refusesChatAndUnverifiedCoordinates(){
        assertNull(WhatsAppViewerDownloadDetector.find((x,y)->0xFFFFFFFF,360,800));
        assertFalse(WhatsAppViewerDownloadDetector.same(new WhatsAppViewerDownloadDetector.Hit(266,54,90),
            new WhatsAppViewerDownloadDetector.Hit(305,54,90),360));
    }
}
