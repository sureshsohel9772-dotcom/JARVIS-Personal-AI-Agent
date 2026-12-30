package com.jarvis.ai;
import org.junit.Test;
import static org.junit.Assert.*;
public class WhatsAppCloneChatVisionTest{
    @Test public void verifiedHeaderRequiresBothLogoAndCheck(){
        WhatsAppViewerDownloadDetector.Pixels blank=(x,y)->0xffffffff;
        assertFalse(WhatsAppCloneChatVision.badge(blank,360,800));
        WhatsAppViewerDownloadDetector.Pixels fixture=(x,y)->{
            if(x>=53&&x<=66&&y>=45&&y<=62)return 0xffa630f5;
            int dx=x-141,dy=y-54;
            if(dx*dx+dy*dy<=31){
                if(Math.abs(dx)<=1&&Math.abs(dy)<=1)return 0xffffffff;
                return 0xff138fe9;
            }
            return 0xffffffff;
        };
        assertTrue(WhatsAppCloneChatVision.badge(fixture,360,800));
        assertFalse(WhatsAppCloneChatVision.badge((x,y)->x>=120&&x<=160?fixture.color(x,y):0xffffffff,360,800));
    }
    @Test public void emptyPlaceholderMustHaveMicAndNoSend(){
        assertTrue(WhatsAppCloneSceneAssist.emptyComposerText("Message",false,true,false));
        assertTrue(WhatsAppCloneSceneAssist.emptyComposerText("Message",true,false,false));
        assertTrue(WhatsAppCloneSceneAssist.emptyComposerText("",false,false,false));
        assertFalse(WhatsAppCloneSceneAssist.emptyComposerText("Message",false,false,false));
        assertFalse(WhatsAppCloneSceneAssist.emptyComposerText("Message",false,true,true));
        assertFalse(WhatsAppCloneSceneAssist.emptyComposerText("Actual older prompt",false,true,false));
        assertTrue(WhatsAppCloneSceneAssist.emptyComposerText("\u200eMessage\u200f",false,true,false));
        assertTrue(WhatsAppCloneSceneAssist.isKnownPlaceholder(" Type a   message "));
        assertFalse(WhatsAppCloneSceneAssist.isKnownPlaceholder("Message\nreal draft"));
        assertFalse(WhatsAppCloneSceneAssist.emptyComposerText("Message",true,true,true));
    }
    @Test public void visualEmptyRequiresUnchangedSnapshotAndMatchedVoiceControl(){
        assertTrue(WhatsAppCloneSceneAssist.visualEmptyStillValid("stale node text","stale node text",true,false));
        assertFalse(WhatsAppCloneSceneAssist.visualEmptyStillValid("new draft","stale node text",true,false));
        assertFalse(WhatsAppCloneSceneAssist.visualEmptyStillValid("stale node text",null,true,false));
        assertFalse(WhatsAppCloneSceneAssist.visualEmptyStillValid("stale node text","stale node text",false,false));
        assertFalse(WhatsAppCloneSceneAssist.visualEmptyStillValid("stale node text","stale node text",true,true));
    }
    @Test public void microphoneShapeNotGenericCircleOrKeyboard(){
        String[] mask={"....####.....","....####.....","....####.....","....####.....",
            "....####.....","....####.....","....####.....",".#..####...#.",
            ".#...###..##.","..#.......#..","..##.....#...","...#######...",
            ".....###.....","......#......","......#......"};
        WhatsAppViewerDownloadDetector.Pixels mic=(x,y)->{
            int dx=x-332,dy=y-468;
            if(dx>=-6&&dx<=6&&dy>=-7&&dy<=7&&mask[dy+7].charAt(dx+6)=='#')return 0xffffffff;
            return dx*dx+dy*dy<=400?0xff1ca657:0xffffffff;
        };
        assertTrue(WhatsAppCloneChatVision.emptyMic(mic,360,800,468));
        WhatsAppViewerDownloadDetector.Pixels darkMic=(x,y)->{
            int dx=x-332,dy=y-468;
            if(dx>=-6&&dx<=6&&dy>=-7&&dy<=7&&mask[dy+7].charAt(dx+6)=='#')return 0xff0b1015;
            return dx*dx+dy*dy<=400?0xff1ca657:0xff0b1015;
        };
        assertTrue(WhatsAppCloneChatVision.emptyMic(darkMic,360,800,468));
        assertFalse(WhatsAppCloneChatVision.emptyMic(darkMic,360,800,510));
        assertFalse(WhatsAppCloneChatVision.emptyMic(mic,360,800,350));
        assertFalse(WhatsAppCloneChatVision.emptyMic((x,y)->0xff1ca657,360,800,468));
    }
    @Test public void submissionMustMatchExactOrExplicitLongTruncation(){
        String p="Create professional artwork "+ "factual visual prompt ".repeat(18)+" unique end";
        assertTrue(WhatsAppCloneSceneAssist.isSubmittedPrompt(p,p));
        assertTrue(WhatsAppCloneSceneAssist.isSubmittedPrompt(p,p.substring(0,180)+"... Read more"));
        assertFalse(WhatsAppCloneSceneAssist.isSubmittedPrompt(p,p.substring(0,50)+"... Read more"));
        assertFalse(WhatsAppCloneSceneAssist.isSubmittedPrompt(p,"other art "+p.substring(0,180)+"... Read more"));
    }
}
