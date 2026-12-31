package com.jarvis.ai;

import org.junit.Test;
import static org.junit.Assert.*;

/** Geometry regression from the recorded Moto G96 5G failure.
 * The accessibility title [250,132][444,190] included the displayed
 * badge [408,146][439,176]. Pixels here are synthetic; no chat data saved. */
public class WhatsAppCloneV1548CombinedHeaderBoundsTest {
    private static final int W=1080,H=2400,CX=424,CY=161,R=16;
    private static final WhatsAppMetaAiIdentityVerifier.Bounds TITLE =
        new WhatsAppMetaAiIdentityVerifier.Bounds(250,132,444,190);

    private static WhatsAppViewerDownloadDetector.Pixels pixels(
        int background, int bx, int by, boolean avatar, boolean badge, boolean check) {
        return (x,y)->{
            if(avatar){
                double d=Math.hypot(x-180,y-CY);
                if(d>=29&&d<=38) return x<180?0xff9b2ef5:0xff0082fb;
            }
            if(badge){
                double dx=x-bx,dy=y-by;
                double theta=Math.atan2(dy,dx);
                if(Math.hypot(dx,dy)<=R*(.91+.12*Math.cos(8*theta))){
                    double sx=dx/R,sy=dy/R;
                    boolean leg1=sx>=-.46&&sx<=-.06&&Math.abs(sy-(.85*sx+.34))<=.15;
                    boolean leg2=sx>=-.10&&sx<=.46&&Math.abs(sy-(-1.05*sx+.18))<=.15;
                    return check&&(leg1||leg2)?0xffbce5fb:0xff0082fb;
                }
            }
            return background;
        };
    }

    private static WhatsAppMetaAiIdentityVerifier.BadgeScanResult scan(
        int bg,int x,int y,boolean avatar,boolean badge,boolean check) {
        return WhatsAppMetaAiIdentityVerifier.scanHeaderVisuals(
            pixels(bg,x,y,avatar,badge,check),W,H,TITLE);
    }
    @Test public void realGeometryCombinedTitleAndBadgeDetectedForBothThemes(){
        for(int bg:new int[]{0xffffffff,0xff111b21}){
            var result=scan(bg,CX,CY,true,true,true);
            assertTrue(result.scanNote,result.blueBadgeFound);
            assertTrue(result.anchoredToTitle);
            assertTrue(result.avatarRingFound);
            assertTrue(result.scanNote.contains("OVERLAPPING_TITLE"));
        }
    }
    @Test public void overlapRequiresActualCheckAndIndependentAvatar(){
        assertFalse(scan(0xffffffff,CX,CY,false,true,true).blueBadgeFound);
        assertFalse(scan(0xffffffff,CX,CY,true,true,false).blueBadgeFound);
        assertFalse(scan(0xffffffff,CX,CY,true,false,false).blueBadgeFound);
    }
    @Test public void offTitleOrOffHeaderBadgeCannotUseOverlapFallback(){
        assertFalse(scan(0xffffffff,330,CY,true,true,true).blueBadgeFound);
        assertFalse(scan(0xffffffff,CX,310,true,true,true).blueBadgeFound);
    }
    @Test public void validOverlapDoesNotOverrideSpoofOrGroupConflict(){
        var visual=scan(0xffffffff,CX,CY,true,true,true);
        for(boolean group:new boolean[]{false,true}){
            var header=new WhatsAppMetaAiIdentityVerifier.HeaderSignals(
                true,false,false,false,group,!group,TITLE,null,15,0,"","conflict");
            assertFalse(WhatsAppMetaAiIdentityVerifier.evaluate(header,visual,false).verified);
        }
        var exact=new WhatsAppMetaAiIdentityVerifier.HeaderSignals(
            true,false,false,false,false,false,TITLE,null,15,0,"","");
        assertTrue(WhatsAppMetaAiIdentityVerifier.evaluate(exact,visual,false).verified);
    }
}
