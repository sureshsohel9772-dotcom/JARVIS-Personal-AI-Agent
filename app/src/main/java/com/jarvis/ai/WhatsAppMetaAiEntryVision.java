package com.jarvis.ai;

/** In-memory, narrowly scoped detector of the dedicated purple Meta AI floating
 * entry above the green new-chat control on WhatsApp's verified Chats home.
 * Never OCRs, stores or transmits chat-list pixels. No coordinate-only fallback.
 */
final class WhatsAppMetaAiEntryVision {
    interface Pixels { int get(int x, int y); }
    static final class Hit {
        final int x,y,width,height;
        Hit(int x,int y,int width,int height){this.x=x;this.y=y;this.width=width;this.height=height;}
        boolean agrees(Hit other){return other!=null && width==other.width && height==other.height
            && Math.abs(x-other.x)<=width*.008 && Math.abs(y-other.y)<=width*.008;}
    }
    // Binary color mask of the seven-petal glyph; not a screenshot or text.
    private static final String[] RING={
        "...........##..............",".........######............",".........######............",
        ".........#######...........","..........#######..####....","...######.#######.#####....",
        ".########..############....",".#########..####.######....",".#########.......######....",
        "..#######........######....",".....##..........######....","..................###......",
        "...####....................",".######.............######.",".######............########",
        ".######............#######.",".#####............#######..","#####..............######..",
        ".####..##..........###.....",".......###.................",".......####..####..........",
        ".......####..######........",".......####..######........",".......####....######......",
        ".......####....####........",".......####................","..........................."
    };
    private static boolean purple(int p){int r=(p>>16)&255,g=(p>>8)&255,b=p&255;
        return b>125 && r>75 && b-g>50 && r-g>20;}
    private static boolean green(int p){int r=(p>>16)&255,g=(p>>8)&255,b=p&255;
        return g>145 && g-r>85 && g-b>50;}
    private static boolean dark(int p){int r=(p>>16)&255,g=(p>>8)&255,b=p&255;
        return r<85&&g<85&&b<85;}
    // A scoped capture may be cropped by the status/navigation bars.
    // Map exactly into display coordinates; reject scaling or multi-window ambiguity.
    static boolean isExactWindowGeometry(int w,int h,int dw,int dh,int l,int t,int r,int b) {
        return dw>=320 && dh>0 && l>=0 && t>=0 && r<=dw && b<=dh
            && r>l && b>t && w==r-l && h==b-t
            && l<=dw*.05 && r>=dw*.95 && t<=dh*.12 && b>=dh*.90;
    }
    static Hit findInWindow(Pixels pixels,int w,int h,int dw,int dh,int l,int t,int r,int b) {
        if(pixels==null || !isExactWindowGeometry(w,h,dw,dh,l,t,r,b))return null;
        Hit hit=find((x,y)->x>=l&&x<r&&y>=t&&y<b?pixels.get(x-l,y-t):0,dw,dh);
        return hit!=null && hit.x>=l && hit.x<r && hit.y>=t && hit.y<b ? hit:null;
    }
    // Never work around an explicit platform denial, secure window or cancellation.
    static boolean mayTryAlternateCapture(String failure) {
        if(failure==null)return false;
        return failure.equals("Android screenshot errorCode=1")
            || failure.equals("Android screenshot errorCode=3")
            || failure.equals("Android screenshot errorCode=4")
            || failure.equals("Android screenshot callback timeout")
            || failure.equals("empty callback")
            || failure.equals("bitmap copy unavailable")
            || failure.startsWith("bitmap copy failed:");
    }

    static Hit find(Pixels pixels,int w,int h){
        if(pixels==null||w<320||h<w*1.55||h>w*2.65)return null;
        // Work in a canonical 540-wide grid. Every lookup is within the
        // lower-right controls strip; no private chat labels are inspected.
        int ch=Math.round(h*540f/w), x0=430,x1=530,y0=Math.round(ch*.57f),y1=Math.round(ch*.90f);
        int bw=x1-x0,bh=y1-y0;
        int[][] rgb=new int[bh][bw];
        boolean[][] p=new boolean[bh][bw];
        for(int y=y0;y<y1;y++)for(int x=x0;x<x1;x++){
            int c=pixels.get(Math.min(w-1,Math.round(x*w/540f)),Math.min(h-1,Math.round(y*w/540f)));
            rgb[y-y0][x-x0]=c;p[y-y0][x-x0]=purple(c);
        }
        int bx=-1,by=-1;double best=0;
        for(int y=Math.round(ch*.63f);y<Math.round(ch*.82f);y++)for(int x=462;x<=508;x++){
            int ix=x-x0,iy=y-y0;
            if(!dark(rgb[iy][ix])||!dark(rgb[iy][ix-20])||!dark(rgb[iy][ix+20])
                ||!dark(rgb[iy-20][ix])||!dark(rgb[iy+20][ix]))continue;
            // Green compose FAB is separate, below the glyph. Require both
            // flanks; the center may contain its black glyph.
            if(iy+90>=bh)continue;
            int greenPairs=0;
            for(int dy=55;dy<=90;dy+=5)
                if(green(rgb[iy+dy][ix-14])&&green(rgb[iy+dy][ix+14]))greenPairs++;
            if(greenPairs<3)continue;
            for(double scale:new double[]{.85,1.0,1.15}){
                int intersection=0,union=0;
                for(int j=0;j<27;j++)for(int i=0;i<27;i++){
                    boolean a=RING[j].charAt(i)=='#';
                    boolean b=p[iy+(int)Math.round((j-13)*scale)][ix+(int)Math.round((i-13)*scale)];
                    if(a&&b)intersection++;
                    if(a||b)union++;
                }
                double score=union==0?0:intersection/(double)union;
                if(score<.64)continue;
                if(bx>=0 && (Math.abs(x-bx)>13||Math.abs(y-by)>13))return null;
                if(score>best){best=score;bx=x;by=y;}
            }
        }
        return bx<0?null:new Hit(Math.round(bx*w/540f),Math.round(by*w/540f),w,h);
    }
}
