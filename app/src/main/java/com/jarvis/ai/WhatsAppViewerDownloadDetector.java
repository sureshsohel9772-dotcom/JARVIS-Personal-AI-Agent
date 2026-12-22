package com.jarvis.ai;

/** Conservative recognition of the down-arrow/tray glyph in a dark image viewer.
 * Uses measured pixel geometry, nearby forward/menu glyphs, and broad light
 * artwork; never uses a blind coordinate. No image pixels are retained. */
final class WhatsAppViewerDownloadDetector {
    interface Pixels { int color(int x, int y); }
    static final class Hit {
        final int x, y, score;
        Hit(int x, int y, int score) { this.x=x; this.y=y; this.score=score; }
    }
    private static final int W=360;
    private static final String[] SHAPE={
        "......#......",
        "......#......",
        "......#......",
        "......#......",
        "......#......",
        "...#..#..#...",
        "...#######...",
        "....#####....",
        ".....###.....",
        "#.....#.....#",
        "##..........#",
        "#############",
        "#############"
    };
    private WhatsAppViewerDownloadDetector() {}
    private static int luma(int c) { return (((c>>>16)&255)*3+((c>>>8)&255)*6+(c&255))/10; }
    private static int clamp(int n,int lo,int hi){return Math.max(lo, Math.min(hi,n));}
    private static boolean ink(Pixels p,int w,int h,int x,int y) {
        return luma(p.color(clamp(Math.round(x*w/(float)W),0,w-1),
            clamp(Math.round(y*w/(float)W),0,h-1)))>=155;
    }
    private static int gray(Pixels p,int w,int h,int x,int y) {
        return luma(p.color(clamp(Math.round(x*w/(float)W),0,w-1),
            clamp(Math.round(y*w/(float)W),0,h-1)));
    }
    static Hit find(Pixels p,int width,int height) {
        if(p==null || width<240 || height<width*1.3) return null;
        int nh=Math.round(height*W/(float)width);
        // A chat list, normal chat, or edit screen cannot satisfy both of
        // these broad dark letterbox and bright landscape image checks.
        int bright=0,dark=0;
        for(int i=1;i<=9;i++){
            int x=i*W/10;
            for(int y:new int[]{nh/2-36,nh/2,nh/2+36})
                if(gray(p,width,height,x,y)>150)bright++;
            for(int y:new int[]{nh/4,nh*3/4})
                if(gray(p,width,height,x,y)<65)dark++;
        }
        if(bright<17 || dark<16) return null;
        Hit best=null;
        for(float scale:new float[]{.85f,1f,1.15f,1.3f}) {
            for(int top=35;top<=88;top++) for(int left=238;left<=286;left++){
                int right=left+Math.round(12*scale),bottom=top+Math.round(12*scale);
                int cx=(left+right)/2,cy=(top+bottom)/2;
                if(!toolbarContext(p,width,height,cx,cy))continue;
                int expected=0,matched=0,black=0,darkMatched=0;
                for(int iy=0;iy<SHAPE.length;iy++)for(int ix=0;ix<13;ix++){
                    int sx=left+Math.round(ix*scale),sy=top+Math.round(iy*scale);
                    boolean light=ink(p,width,height,sx,sy);
                    if(SHAPE[iy].charAt(ix)=='#'){expected++;if(light)matched++;}
                    else{black++;if(!light)darkMatched++;}
                }
                int coverage=100*matched/expected;
                int specificity=100*darkMatched/black;
                if(coverage<77 || specificity<72)continue;
                // The lower tray and diagonal arrow are independently required.
                if(!ink(p,width,height,cx,top+Math.round(8*scale))
                    || !ink(p,width,height,cx,top+Math.round(12*scale)))continue;
                int score=(coverage+specificity)/2;
                if(best!=null && (Math.abs(cx-best.x)>7 || Math.abs(cy-best.y)>7))return null;
                if(best==null||score>best.score)best=new Hit(cx,cy,score);
            }
        }
        return best==null || best.score<82 ? null :
            new Hit(Math.round(best.x*width/(float)W),Math.round(best.y*width/(float)W),best.score);
    }
    private static boolean toolbarContext(Pixels p,int w,int h,int x,int y){
        // The candidate is within a dark toolbar; the viewer also has two
        // separate bright action glyphs to its right (forward, menu).
        int dark=0;
        for(int dx:new int[]{-15,15})for(int dy:new int[]{-8,0,8})
            if(gray(p,w,h,x+dx,y+dy)<75) dark++;
        if(dark<5) return false;
        int forward=0,menu=0;
        for(int dy=-9;dy<=9;dy+=2){
            for(int dx=30;dx<=53;dx+=2)if(ink(p,w,h,x+dx,y+dy))forward++;
            for(int dx=65;dx<=83;dx+=2)if(ink(p,w,h,x+dx,y+dy))menu++;
        }
        return forward>=7 && menu>=2;
    }
    static boolean same(Hit a,Hit b,int screenWidth) {
        if(a==null||b==null||screenWidth<=0)return false;
        int tol=Math.max(4,screenWidth/100);
        return Math.abs(a.x-b.x)<=tol&&Math.abs(a.y-b.y)<=tol;
    }
}
