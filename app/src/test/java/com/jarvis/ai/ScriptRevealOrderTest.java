package com.jarvis.ai;

import java.util.*;
import org.junit.Test;
import static org.junit.Assert.*;

public class ScriptRevealOrderTest {
    @Test public void followsScriptRatherThanLeftToRight(){
        var a=new InfographicLayerPlan.Box(0,50,100,150);
        var b=new InfographicLayerPlan.Box(100,50,200,150);
        var c=new InfographicLayerPlan.Box(200,50,300,150);
        var labels=Arrays.asList(new InfographicLayerPlan.Label(a,"₹१ से ३ लाख"),
            new InfographicLayerPlan.Label(b,"पानी बेचने का बिजनेस"),
            new InfographicLayerPlan.Label(c,"₹५० हजार से ₹१ लाख"));
        var o=ScriptRevealOrder.order(Arrays.asList(a,b,c),labels,
            "अगर मैं तुम्हें बताऊँ कि सिर्फ 1 से 3 लाख रुपये लगाकर ऐसा बिजनेस शुरू कर सकते हो जिसमें हर महीने 50 हजार से 1 लाख तक की कमाई हो जाए और वो भी पानी बेचकर",180);
        assertEquals(3,o.matched);assertEquals(Arrays.asList(a,c,b),o.boxes);
        assertTrue(o.starts[0]<o.starts[1]);assertTrue(o.starts[1]<o.starts[2]);
    }
    @Test public void faintConnectorsDoNotMergePanelsAndNoInkLost(){
        int w=320,h=180;int[] pixels=new int[w*h];Arrays.fill(pixels,0xfffdfdfd);
        paint(pixels,w,65,8,255,30);
        paint(pixels,w,10,55,98,155);paint(pixels,w,116,55,204,155);paint(pixels,w,222,55,310,155);
        paint(pixels,w,98,93,116,98);paint(pixels,w,204,93,222,98);
        var p=InfographicLayerPlan.analyze(pixels,w,h);
        assertTrue(p.layers.size()>=4);
        for(int y=0;y<h;y++)for(int x=0;x<w;x++)if(pixels[y*w+x]==0xff113b62){
            int count=0;for(var box:p.layers)if(x>=box.left&&x<box.right&&y>=box.top&&y<box.bottom)count++;
            assertEquals(1,count);
        }
        for(int i=0;i<p.layers.size();i++)assertEquals(1,p.motion(i,.74f).alpha,0f);
    }
    @Test public void splitCannotCutOcrLabel(){
        int w=320,h=180;int[] pixels=new int[w*h];Arrays.fill(pixels,0xfffdfdfd);
        paint(pixels,w,30,50,120,120);paint(pixels,w,200,50,290,120);
        var wholeLabel=new InfographicLayerPlan.Label(new InfographicLayerPlan.Box(30,49,290,121),"लंबा शीर्षक");
        var p=InfographicLayerPlan.analyze(pixels,w,h,"लंबा शीर्षक",Collections.singletonList(wholeLabel));
        assertEquals(1,p.layers.size());
    }
    private static void paint(int[] p,int w,int l,int t,int r,int b){
        for(int y=t;y<b;y++)for(int x=l;x<r;x++)p[y*w+x]=0xff113b62;
    }
}
