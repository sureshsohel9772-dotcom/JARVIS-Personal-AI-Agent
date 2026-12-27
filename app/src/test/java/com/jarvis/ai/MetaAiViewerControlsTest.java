package com.jarvis.ai;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import com.jarvis.ai.AutomationDriver.UiElementInfo;
import org.junit.Test;
import static org.junit.Assert.*;

public class MetaAiViewerControlsTest {
    private UiElementInfo node(String cls, String text, String desc, String hint,
        boolean click, boolean edit, int l,int t,int r,int b) {
        return new UiElementInfo("",cls,desc,text,hint,click,edit,false,true,l,t,r,b);
    }
    @Test public void recognizesComposeImageCardAndMatchesCurrentPrompt() {
        String prompt="Create a professional 16:9 aspect ratio, 4K resolution opening infographic.";
        UiElementInfo card=node("android.view.View","","","",true,false,40,730,1040,1292);
        UiElementInfo reply=node("android.widget.EditText","","","Reply...",true,true,40,1980,1040,2170);
        UiElementInfo sent=node("android.widget.TextView",prompt.substring(0,60)+"...","","",true,false,160,270,1040,490);
        UiElementInfo avatar=node("android.widget.ImageView","","profile","",true,false,0,40,100,140);
        List<UiElementInfo> chat=Arrays.asList(card,reply,sent,avatar);
        assertSame(card,MetaAiViewerControls.imageCard(chat));
        assertTrue(MetaAiStepAutomation.matchesCurrentCard(chat,Arrays.asList(prompt,"Completely different second scene"),0));
        assertFalse(MetaAiStepAutomation.matchesCurrentCard(chat,Arrays.asList(prompt,prompt+" different"),0));
    }

    @Test public void nativeReplyComposerBeatsStaleDraftAndCurrentImageProvesSubmission() {
        String prompt="Create an infographic on a white background showing a listener and a speaker.";
        String other="Create an infographic on a white background showing a savings account.";
        List<String> prompts=Arrays.asList(prompt,other);
        UiElementInfo stale=node("android.widget.EditText",prompt,"","",true,true,30,250,1050,440);
        UiElementInfo sent=node("android.widget.TextView",prompt,"","",false,false,150,490,1040,700);
        UiElementInfo card=node("android.view.View","","","",true,false,40,730,1040,1292);
        UiElementInfo reply=node("android.widget.EditText","Reply…","","Reply…",true,true,40,1980,1040,2170);
        List<UiElementInfo> chat=Arrays.asList(stale,sent,card,reply);
        assertSame(reply, MetaAiViewerControls.chatComposer(chat));
        assertSame(card, MetaAiViewerControls.currentSceneCard(chat,prompts,0));
        assertTrue(MetaAiStepAutomation.nativeSubmissionEvidence(chat,prompts,0));
        assertFalse(MetaAiStepAutomation.nativeSubmissionEvidence(chat,prompts,1));
        // The same current result is positive evidence even if its composer readback is stale.
        UiElementInfo draft=node("android.widget.EditText",prompt,"","Reply...",true,true,40,1980,1040,2170);
        assertTrue(MetaAiStepAutomation.nativeSubmissionEvidence(Arrays.asList(sent,card,draft),prompts,0));
        assertFalse(MetaAiStepAutomation.nativeSubmissionEvidence(Arrays.asList(draft),prompts,0));
    }

    @Test public void rejectsAmbiguousTruncationAndOldArtworkAboveLatestPrompt() {
        String shared="Create an infographic on a white background with navy thin-line illustrations ";
        List<String> prompts=Arrays.asList(shared+"showing a listener",shared+"showing a teacher");
        UiElementInfo ambiguous=node("android.widget.TextView",shared+"...","","",false,false,150,250,1040,490);
        UiElementInfo oldCard=node("android.view.View","","","",true,false,40,730,1040,1292);
        UiElementInfo current=node("android.widget.TextView",prompts.get(1),"","",false,false,150,1350,1040,1600);
        UiElementInfo reply=node("android.widget.EditText","","","Reply...",true,true,40,1980,1040,2170);
        assertNull(MetaAiViewerControls.currentSceneCard(Arrays.asList(ambiguous,oldCard,reply),prompts,0));
        assertNull(MetaAiViewerControls.currentSceneCard(Arrays.asList(ambiguous,oldCard,current,reply),prompts,1));
        assertNull(MetaAiViewerControls.currentSceneCard(Arrays.asList(ambiguous,oldCard,current,reply),prompts,0));
    }
    @Test public void viewerIsNotAChatComposerOrGeneratedCard() {
        List<UiElementInfo> nodes=Arrays.asList(
            node("android.view.View","Share","","",true,false,850,114,1030,224),
            node("android.widget.EditText","","","Describe your changes...",true,true,160,2160,920,2260),
            node("android.view.View","","","",true,false,50,846,1030,1397));
        assertTrue(MetaAiViewerControls.isViewer(nodes));
        assertNull(MetaAiViewerControls.imageCard(nodes));
        assertFalse(MetaAiViewerControls.isViewer(Collections.singletonList(nodes.get(0))));
        // New native layout has only X and download; the edit composer still identifies the viewer.
        assertTrue(MetaAiViewerControls.isViewer(Arrays.asList(nodes.get(1),nodes.get(2))));
        assertNull(MetaAiViewerControls.imageCard(Arrays.asList(nodes.get(1),nodes.get(2))));
    }
    @Test public void downloadLabelCanBeRepeatedOnComposeNode() {
        UiElementInfo download=node("android.view.View","Download","Download","",true,false,708,114,818,224);
        assertSame(download,MetaAiStepAutomation.findDownloadButton(Collections.singletonList(download)));
    }
    @Test public void visualInfographicRejectsSmallIconsAndTextOnlyResponse() {
        MetaAiDownloadIconDetector.Pixels graphic=(x,y)-> x>=90 && x<=990 && y>=890 && y<=1130
            && (x<140 || x>950 || (x>300 && x<760 && y>970 && y<1040)) ? 0x00b6e6 : 0xffffff;
        ChatGptSendIconDetector.Bounds found=MetaAiDownloadIconDetector.findInfographic(graphic,1080,2400,490,1980);
        assertNotNull(found);
        assertTrue((found.left+found.right)/2>400 && (found.left+found.right)/2<680);
        assertNull(MetaAiDownloadIconDetector.findInfographic((x,y)->0xffffff,1080,2400,490,1980));
        assertNull(MetaAiDownloadIconDetector.findInfographic(graphic,1080,2400,1200,1980));
    }
    @Test public void standaloneDownloadRequiresCloseAndFullscreenImage() {
        int width=1080,height=2400,cx=975,cy=169,r=55;
        MetaAiDownloadIconDetector.Pixels pixels=(x,y)->{
            if (y>=916 && y<=1467 && x>=50 && x<=1030) return 0xffffff;
            int dx=x-cx,dy=y-cy,closeX=x-(width-cx);
            if (Math.abs(closeX)<=20 && Math.abs(dy)<=20
                && Math.abs(Math.abs(closeX)-Math.abs(dy))<4) return 0xffffff;
            if ((Math.abs(dx)<3 && dy>=-25 && dy<=7)
                || (dy>=-7 && dy<=7 && Math.abs(Math.abs(dx)-(7-dy))<4)
                || (Math.abs(Math.abs(dx)-22)<4 && dy>=5 && dy<=20)
                || (Math.abs(dy-21)<4 && Math.abs(dx)<=22)) return 0xffffff;
            return dx*dx+dy*dy<r*r || closeX*closeX+dy*dy<r*r?0x1a1a1a:0;
        };
        ChatGptSendIconDetector.Bounds hit=MetaAiDownloadIconDetector.findStandalone(pixels,width,height);
        assertNotNull(hit);
        assertTrue(Math.abs((hit.left+hit.right)/2-cx)<16);
        assertNull(MetaAiDownloadIconDetector.findStandalone((x,y)->x<200 && y<300?0:pixels.color(x,y),width,height));
        assertNull(MetaAiDownloadIconDetector.findStandalone((x,y)->0xffffff,width,height));
    }
    @Test public void visualArrowTrayRequiresDarkViewerAndShareAnchor() {
        int width=1080,height=2400,cx=764,cy=169,r=55;
        MetaAiDownloadIconDetector.Pixels pixels=(x,y)->{
            int dx=x-cx,dy=y-cy;
            if ((Math.abs(dx)<3 && dy>=-25 && dy<=7)
                || (dy>=-7 && dy<=7 && Math.abs(Math.abs(dx)-(7-dy))<4)
                || (Math.abs(Math.abs(dx)-22)<4 && dy>=5 && dy<=20)
                || (Math.abs(dy-21)<4 && Math.abs(dx)<=22)) return 0xffffff;
            return dx*dx+dy*dy<r*r?0x1a1a1a:0;
        };
        ChatGptSendIconDetector.Bounds hit=MetaAiDownloadIconDetector.find(pixels,width,height,849,114,1030,224);
        assertNotNull(hit);
        assertTrue(Math.abs((hit.left+hit.right)/2-cx)<15);
        assertNull(MetaAiDownloadIconDetector.find((x,y)->0xffffff,width,height,849,114,1030,224));
        assertNull(MetaAiDownloadIconDetector.find(pixels,width,height,40,114,220,224));
    }
}
