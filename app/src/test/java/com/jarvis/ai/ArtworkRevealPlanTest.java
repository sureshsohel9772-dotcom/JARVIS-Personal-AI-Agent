package com.jarvis.ai;

import org.junit.Test;
import java.util.*;
import static org.junit.Assert.*;

public class ArtworkRevealPlanTest {
    @Test public void ownsEveryInkPixelAndDoesNotMaskBlankPaper(){
        int w=320,h=180;int[] p=new int[w*h];Arrays.fill(p,0xfffcfcfc);
        fill(p,w,70,5,250,21);fill(p,w,26,47,94,58);
        fill(p,w,25,70,90,125);fill(p,w,25,139,90,153);
        fill(p,w,126,70,193,125);fill(p,w,225,70,290,125);
        List<InfographicLayerPlan.Label> labels=Arrays.asList(
            label(70,5,250,21,"बिजनेस"),label(26,47,94,58,"निवेश"),label(25,139,90,153,"1 लाख"));
        ArtworkRevealPlan plan=ArtworkRevealPlan.analyze(p,w,h,"बिजनेस निवेश 1 लाख",labels);
        assertTrue(plan.textLayers>=2);
        assertTrue(plan.iconLayers>=3);
        assertEquals(0,plan.owners[0]);
        assertNotEquals(plan.owners[52*w+50],plan.owners[90*w+50]);
        for(int i=0;i<p.length;i++)if(ArtworkRevealPlan.ink(p[i]))assertTrue(plan.owners[i]>0);
        for(int i=0;i<plan.layers.size();i++){
            assertEquals(0,plan.motion(i,0).alpha,0);
            assertEquals(1,plan.motion(i,.84f).alpha,0);
            if(i>0)assertTrue(plan.starts[i]>plan.starts[i-1]);
        }
    }
    @Test public void distinctArtworkIslandsNotOnePanel(){
        int w=320,h=180;int[] p=new int[w*h];Arrays.fill(p,0xfffcfcfc);
        fill(p,w,20,46,100,58);fill(p,w,25,72,55,110);fill(p,w,62,72,94,110);
        fill(p,w,25,125,94,139);
        ArtworkRevealPlan plan=ArtworkRevealPlan.analyze(p,w,h,"शुरुआती निवेश 1 लाख",
            Arrays.asList(label(20,46,100,58,"शुरुआती निवेश"),label(25,125,94,139,"1 लाख")));
        assertTrue(plan.owners[85*w+38]>0);assertTrue(plan.owners[85*w+80]>0);
        assertNotEquals(plan.owners[85*w+38],plan.owners[85*w+80]);
        assertNotEquals(plan.owners[50*w+40],plan.owners[85*w+38]);
    }
    private static InfographicLayerPlan.Label label(int l,int t,int r,int b,String s){
        return new InfographicLayerPlan.Label(new InfographicLayerPlan.Box(l,t,r,b),s);
    }
    private static void fill(int[] p,int w,int l,int t,int r,int b){
        for(int y=t;y<b;y++)for(int x=l;x<r;x++)p[y*w+x]=0xff113b62;
    }
}
