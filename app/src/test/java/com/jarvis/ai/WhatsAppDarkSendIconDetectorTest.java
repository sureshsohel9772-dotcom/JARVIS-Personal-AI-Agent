package com.jarvis.ai;

import org.junit.Test;
import static org.junit.Assert.*;

/** Reproduce the observed long, keyboard-open composer and contrast glyph,
 * without including user screenshots or chat contents in the repository. */
public class WhatsAppDarkSendIconDetectorTest {
    private static final String[] PLANE={
        ".................",".................",".##..............",
        ".####............",".#######.........",".#########.......",
        ".###########.....","....###########..",".......########..",
        "...###########...",".###########.....",".########........",
        ".######..........",".###.............",".#...............",
        ".................","................."
    };
    private static final String[] MIC={
        ".......###.......","......#####......","......#####......",
        "......#####......","......#####......","......#####......",
        "......#####......","......#####......","...#..#####.##...",
        "...##..###..##...","...##......##....","....###...###....",
        ".....######......",".......##........",".......##........",
        "........#........","................."
    };
    private static final String[] PLAY={
        ".................",".................","...##............",
        "...####..........","...######........","...########......",
        "...##########....","...############..","...##############",
        "...############..","...##########....","...########......",
        "...######........","...####..........","...##............",
        ".................","................."
    };
    private static ChatGptSendIconDetector.Pixels icon(int w,int cx,int cy,String[] mask,int ink){
        int r=Math.round(w/18f);
        return (x,y)->{
            int dx=x-cx,dy=y-cy;
            if(dx*dx+dy*dy>r*r)return 0xff0a1014;
            int mx=Math.round(dx*20f/r)+8,my=Math.round(dy*20f/r)+8;
            if(mask!=null&&mx>=0&&mx<17&&my>=0&&my<17&&mask[my].charAt(mx)=='#')return ink;
            return 0xff21c063;
        };
    }
    private static ChatGptSendIconDetector.Bounds detect(int scale,String[] mask,int ink){
        int w=360*scale,h=800*scale;
        return ChatGptSendIconDetector.findWhatsAppComposerSend(
            icon(w,332*scale,465*scale,mask,ink),w,h,47*scale,301*scale,266*scale,486*scale);
    }
    @Test public void expandedDarkComposerWithImeFindsPaperPlaneAtMultipleScales(){
        for(int scale:new int[]{1,2,3,4}){
            ChatGptSendIconDetector.Bounds b=detect(scale,PLANE,0xff0a1014);
            assertNotNull(b);
            assertTrue(Math.abs((b.left+b.right)/2-332*scale)<=2*scale);
            assertTrue(Math.abs((b.top+b.bottom)/2-465*scale)<=2*scale);
        }
    }
    @Test public void whitePlaneStillRecognized(){
        assertNotNull(detect(3,PLANE,0xffffffff));
    }
    @Test public void rejectsMicrophoneAndPlainGreenButton(){
        assertNull(detect(3,MIC,0xff0a1014));
        assertNull(detect(3,MIC,0xffffffff));
        assertNull(detect(3,null,0xff0a1014));
        assertNull(detect(3,PLAY,0xff0a1014));
    }
    @Test public void rejectsStaleComposerOrUnrelatedGreenAction(){
        int w=1080,h=2400;
        assertNull(ChatGptSendIconDetector.findWhatsAppComposerSend(
            icon(w,997,1396,PLANE,0xff0a1014),w,h,140,300,797,700));
        assertNull(ChatGptSendIconDetector.findWhatsAppComposerSend(
            icon(w,997,800,PLANE,0xff0a1014),w,h,140,902,797,1458));
        assertNull(ChatGptSendIconDetector.findWhatsAppComposerSend(
            icon(w,997,1396,PLANE,0xff0a1014),w,h,140,902,797,2600));
    }
}
