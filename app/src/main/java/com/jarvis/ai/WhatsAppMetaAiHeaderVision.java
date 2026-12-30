package com.jarvis.ai;

/** Theme-aware, header-only visual corroboration. Never establishes identity alone:
 * callers also require a live WhatsApp window and exact accessible Meta AI title. */
final class WhatsAppMetaAiHeaderVision {
    interface Pixels { int color(int x,int y); }
    private WhatsAppMetaAiHeaderVision() {}
    // Coordinates are normalized to physical display width; optional window captures
    // are translated by their verified display offsets, never stretched.
    static boolean matches(Pixels p,int width,int height,int offsetX,int offsetY) {
        if(p==null||width<240||height<100||offsetX!=0||offsetY<0)return false;
        int purple=0;
        for(int y=39;y<=69;y++)for(int x=43;x<=77;x++){
            int c=pixel(p,width,height,offsetY,x,y),r=(c>>16)&255,g=(c>>8)&255,b=c&255;
            if(b>120&&r>90&&b>g+40&&r>g+30)purple++;
        }
        if(purple<35)return false;
        int lightHits=0,darkHits=0;
        for(int cy=43;cy<=65;cy++)for(int cx=127;cx<=158;cx++){
            int blue=0,white=0,around=0,darkAround=0,darkCenter=0,blueX=0,blueY=0;
            for(int dy=-6;dy<=6;dy++)for(int dx=-6;dx<=6;dx++){
                int c=pixel(p,width,height,offsetY,cx+dx,cy+dy),r=(c>>16)&255,g=(c>>8)&255,b=c&255;
                if(r<110&&b>150&&g>r+25&&b>g+15){blue++;blueX+=dx;blueY+=dy;}
                boolean dark=Math.max(r,Math.max(g,b))<95;
                if(Math.abs(dx)<=2&&Math.abs(dy)<=2){
                    if(r>180&&g>180&&b>180)white++;
                    if(dark)darkCenter++;
                }
                if(Math.abs(dx)==6||Math.abs(dy)==6){
                    if(r>218&&g>218&&b>218)around++;
                    if(dark)darkAround++;
                }
            }
            if(blue>=53&&blue<=115&&white>=1&&around>=22)lightHits++;
            // Dark theme: blue badge contains a dark check. Require interior
            // cutout, surrounding dark toolbar, and check-shaped diagonal.
            if(blue>=47&&blue<=95&&darkCenter>=3&&darkCenter<=16&&darkAround>=33
                &&Math.abs(blueX)<=blue&&Math.abs(blueY)<=blue) {
                int check=0;
                for(int[] d:new int[][]{{-2,0},{-1,1},{0,1},{1,0},{2,-1},{3,-2}}){
                    int c=pixel(p,width,height,offsetY,cx+d[0],cy+d[1]);
                    if(Math.max((c>>16)&255,Math.max((c>>8)&255,c&255))<110)check++;
                }
                if(check>=4)darkHits++;
            }
        }
        return lightHits>=2||darkHits>=1;
    }
    private static int pixel(Pixels p,int w,int h,int offsetY,int x,int y){
        int px=Math.round(x*w/360f),py=Math.round(y*w/360f)-offsetY;
        if(px<0||px>=w||py<0||py>=h)return 0xff808080;
        return p.color(px,py);
    }
}
