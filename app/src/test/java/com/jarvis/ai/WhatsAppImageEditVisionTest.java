package com.jarvis.ai;

import org.junit.Test;
import static org.junit.Assert.*;

/** Synthetic geometry derived from the user's recorded 1080x2400 Image edit
 * layout; no private screenshot or prompt is stored in the repository. */
public class WhatsAppImageEditVisionTest {
    private static final int W=360,H=800;
    private static WhatsAppImageEditVision.Pixels editor(boolean overflow,boolean clipped){
        return (x,y)->{
            if(overflow&&Math.abs(x-325)<=1){
                for(int center:new int[]{60,65,70})if(Math.abs(y-center)<=1)return 0xfffafafa;
            }
            int bot=clipped?260:410;
            if(x>=13&&x<347&&y>=223&&y<bot){
                // sparse artwork, pure white edge margins
                return x>65&&x<118&&y>260&&y<385?0xff245887:0xfff8f8f8;
            }
            return 0xff0d1418;
        };
    }
    @Test public void insetLandscapeAndOverflowDetected(){
        WhatsAppImageEditVision.Hit h=WhatsAppImageEditVision.find(editor(true,false),W,H);
        assertNotNull(h);
        assertTrue(Math.abs(h.x-325)<=2);
        assertTrue(Math.abs(h.y-65)<=2);
        assertTrue(h.left>=12&&h.right>=346);
        assertTrue(h.top>=222&&h.bottom>=408);
        assertTrue(WhatsAppImageEditVision.same(h,h,W));
    }
    @Test public void noMenuOrClippedCardRejected(){
        assertNull(WhatsAppImageEditVision.find(editor(false,false),W,H));
        assertNull(WhatsAppImageEditVision.find(editor(true,true),W,H));
        assertNull(WhatsAppImageEditVision.find((x,y)->0xfff5f5f5,W,H));
    }
    @Test public void exactMenuLabelsOnly(){
        for(String s:new String[]{"Save","Save copy","Save a copy","Save image","Save to gallery","Download","Download image"})
            assertTrue(WhatsAppImageEditVision.saveLabel(s));
        for(String s:new String[]{"Forward","Copy","Share","Save changes","Save to chat","Report","Download another image",
            "Auto save settings","Unsave","Save or share","Cancel"})
            assertFalse(WhatsAppImageEditVision.saveLabel(s));
    }
    @Test public void separateEditorTitleAndMetaSubtitleRequired(){
        assertTrue(WhatsAppImageEditVision.exactHeader("Image edit","Meta AI"));
        assertTrue(WhatsAppImageEditVision.exactHeader("Image edit","#2 Meta Al"));
        assertFalse(WhatsAppImageEditVision.exactHeader("Edit image","Meta AI"));
        assertFalse(WhatsAppImageEditVision.exactHeader("Image edit","Private contact"));
        assertFalse(WhatsAppImageEditVision.exactHeader("Image edit","Not Meta AI"));
    }
}
