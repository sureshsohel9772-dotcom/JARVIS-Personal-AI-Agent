package com.jarvis.ai;
import java.util.Arrays;
import org.junit.Test;
import static org.junit.Assert.*;

public class InfographicLayerPlanTest {
    private void fill(int[] a,int w,int l,int t,int r,int b,int color){
        for(int y=t;y<b;y++)for(int x=l;x<r;x++)a[y*w+x]=color;
    }
    @Test public void separatedRegionsRevealProgressivelyAndRetainInk(){
        int w=320,h=180;int[] a=new int[w*h];Arrays.fill(a,0xfffdfdfd);
        for(int y=3;y<h;y+=5)for(int x=3;x<w;x+=5)a[y*w+x]=0xffe5e5e5;
        fill(a,w,65,9,255,24,0xff20364e);
        fill(a,w,19,46,97,106,0xff25485d);
        fill(a,w,119,46,199,106,0xff25485d);
        fill(a,w,221,46,301,106,0xff25485d);
        fill(a,w,28,135,292,157,0xff35a3be);
        InfographicLayerPlan p=InfographicLayerPlan.analyze(a,w,h);
        assertTrue(p.layers.size()>=5);
        assertNotNull(p.blankPatch);
        for(int y=0;y<h;y++)for(int x=0;x<w;x++){
            if((a[y*w+x]&255)>200)continue;
            int n=0;for(InfographicLayerPlan.Box b:p.layers)if(x>=b.left&&x<b.right&&y>=b.top&&y<b.bottom)n++;
            assertEquals(1,n);
        }
        for(int i=0;i<p.layers.size();i++){
            assertEquals(0,p.motion(i,0).alpha,0f);
            assertEquals(1,p.motion(i,.74f).alpha,0f);
            assertEquals(1,p.motion(i,.74f).scale,0f);
        }
        assertEquals(0,InfographicLayerPlan.scroll(.8f),0f);
        assertEquals(1,InfographicLayerPlan.scroll(1),0f);
    }
    @Test public void denseArtFallsBackToSingleGroup(){
        int[] a=new int[320*180];Arrays.fill(a,0xff14273c);
        InfographicLayerPlan p=InfographicLayerPlan.analyze(a,320,180);
        assertEquals(1,p.layers.size());assertNull(p.blankPatch);
    }
}
