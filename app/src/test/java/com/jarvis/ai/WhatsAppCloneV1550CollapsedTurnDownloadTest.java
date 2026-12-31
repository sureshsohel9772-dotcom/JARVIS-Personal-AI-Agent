package com.jarvis.ai;

import org.junit.Test;
import java.util.Arrays;
import java.util.List;
import static org.junit.Assert.*;

public class WhatsAppCloneV1550CollapsedTurnDownloadTest {
    private static final String PREFIX = "Create a professional text-free editorial infographic illustration in 16:9 landscape, 4K resolution, on an absolutely pure flat white background. Arrange exactly two independent illustration cells in a 2-column by 1-row equal grid, strictly ordered from left to right. Cell 1, left: Illustrate a communication instructor introducing the fourth technique.";
    private static final String SCENE = PREFIX + " Show an instructor raising exactly four fingers.";
    private static final String OTHER = PREFIX.replace("fourth technique","third technique") + " Show a different instructor.";
    @Test public void uniqueCollapsedOutgoingRecognized(){
        List<String> all=Arrays.asList(OTHER,SCENE);
        assertTrue(WhatsAppCloneTurnEvidence.matches(SCENE,PREFIX+"… Read more 3:54 pm",false,all));
        assertTrue(WhatsAppCloneTurnEvidence.matches(SCENE,PREFIX,true,all));
        assertTrue(WhatsAppCloneTurnEvidence.matches(SCENE,SCENE,false,all));
        assertFalse(WhatsAppCloneTurnEvidence.matches(SCENE,PREFIX,false,all));
        assertFalse(WhatsAppCloneTurnEvidence.matches(SCENE,OTHER,true,all));
    }
    @Test public void ambiguousOrShortPrefixRejected(){
        assertFalse(WhatsAppCloneTurnEvidence.matches(SCENE,PREFIX+" Read more",false,Arrays.asList(SCENE,PREFIX+" Other content")));
        assertFalse(WhatsAppCloneTurnEvidence.matches(SCENE,"Create a professional… Read more",false,Arrays.asList(SCENE,OTHER)));
        assertFalse(WhatsAppCloneTurnEvidence.matches(SCENE,SCENE,false,Arrays.asList(SCENE,SCENE)));
    }
    @Test public void clippedBubbleAndWideImageGeometry(){
        WhatsAppCloneTurnEvidence.Pixels p=(x,y)->{
            if(x>=138&&x<1035&&y>=234&&y<1101)return 0xffd9fdd3;
            if(x>=217&&x<940&&y>=1284&&y<1713&&(x<380||x>620))return 0xff194575;
            return 0xfff8f5f0;
        };
        var bubbles=WhatsAppCloneTurnEvidence.outgoingBubbles(p,1080,2400,216,2147);
        assertEquals(1,bubbles.size());
        assertEquals(234,bubbles.get(0).top);
        var art=WhatsAppCloneTurnEvidence.artworkInkBand(p,1080,2400,bubbles.get(0).bottom+3,2147);
        assertNotNull(art);
        assertTrue(art.cy()>1217&&art.cy()<1763);
        assertTrue(WhatsAppCloneTurnEvidence.landscapeCrops(art,1080,2400,1104,2147).stream().anyMatch(b->b.width()>=950));
        assertNull(WhatsAppCloneTurnEvidence.artworkInkBand(p,1080,2400,1104,1250));
    }
    @Test public void darkInsetViewerArtworkNotNeutralChat(){
        WhatsAppCloneTurnEvidence.Pixels p=(x,y)->x>=40&&x<1040&&y>=668&&y<1231?0xffffffff:0xff0c1115;
        var b=WhatsAppCloneTurnEvidence.viewerArtworkFrame(p,1080,2400);
        assertNotNull(b);
        assertTrue(Math.abs(b.left-40)<5&&Math.abs(b.top-668)<5&&Math.abs(b.right-1040)<5);
        assertNull(WhatsAppCloneTurnEvidence.viewerArtworkFrame((x,y)->0xffffffff,1080,2400));
    }
    @Test public void sameSubmittedBubbleMustBeStableAndUnique(){
        var original=new WhatsAppCloneTurnEvidence.Box(138,234,1035,1101);
        var stable=new WhatsAppCloneTurnEvidence.Box(138,234,1035,1101);
        var moved=new WhatsAppCloneTurnEvidence.Box(138,334,1035,1201);
        var unrelated=new WhatsAppCloneTurnEvidence.Box(100,1300,900,1500);
        assertSame(stable,WhatsAppCloneTurnEvidence.sameAnchor(original,Arrays.asList(stable,unrelated),1080));
        assertTrue(original.containsTextAnchor(new WhatsAppCloneTurnEvidence.Box(160,234,1000,2150)));
        assertFalse(original.containsTextAnchor(new WhatsAppCloneTurnEvidence.Box(160,1127,1000,2140)));
        assertNull(WhatsAppCloneTurnEvidence.sameAnchor(original,Arrays.asList(moved,unrelated),1080));
        assertNull(WhatsAppCloneTurnEvidence.sameAnchor(original,Arrays.asList(stable,stable),1080));
    }
    private static WhatsAppCloneChatNavigator.NodeSnapshot download(int l,int r) {
        return new WhatsAppCloneChatNavigator.NodeSnapshot("com.whatsapp:id/download","ImageButton","","Download",
            true,false,true,true,false,l,135,r,235);
    }
    @Test public void directDownloadNodeAndAmbiguousControls(){
        var plan=WhatsAppCloneChatNavigator.inspectViewerHierarchy(Arrays.asList(download(835,935)),1080,2400);
        var hit=WhatsAppCloneVisualSaver.directDownloadHit(plan,1080,2400);
        assertNotNull(hit);
        assertEquals(885,hit.x);
        assertEquals(185,hit.y);
        var ambiguous=WhatsAppCloneChatNavigator.inspectViewerHierarchy(Arrays.asList(download(620,720),download(835,935)),1080,2400);
        assertNull(WhatsAppCloneVisualSaver.directDownloadHit(ambiguous,1080,2400));
    }
}
