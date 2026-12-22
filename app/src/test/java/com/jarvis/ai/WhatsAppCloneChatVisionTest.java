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
    @Test public void submissionMustMatchExactOrExplicitLongTruncation(){
        String p="Create professional artwork "+ "factual visual prompt ".repeat(18)+" unique end";
        assertTrue(WhatsAppCloneSceneAssist.isSubmittedPrompt(p,p));
        assertTrue(WhatsAppCloneSceneAssist.isSubmittedPrompt(p,p.substring(0,180)+"... Read more"));
        assertFalse(WhatsAppCloneSceneAssist.isSubmittedPrompt(p,p.substring(0,50)+"... Read more"));
        assertFalse(WhatsAppCloneSceneAssist.isSubmittedPrompt(p,"other art "+p.substring(0,180)+"... Read more"));
    }
}
