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
    // Relative channel separation handles dim, bright and color-managed captures.
    private static boolean purple(int p){int r=(p>>16)&255,g=(p>>8)&255,b=p&255;
        return b>=65 && b-g>=24 && (r-g>=8 || b-r>=20) && b>=r*.80;}
    private static boolean green(int p){int r=(p>>16)&255,g=(p>>8)&255,b=p&255;
        return g>=75 && g-r>=32 && g-b>=20;}
    private static boolean neutral(int p){int r=(p>>16)&255,g=(p>>8)&255,b=p&255;
        return Math.max(r,Math.max(g,b))-Math.min(r,Math.min(g,b))<=42;}
    static final class Inspection {
        final Hit hit; final String detail;
        Inspection(Hit hit,String detail){this.hit=hit;this.detail=detail;}
    }
    // A scoped capture may be cropped by the status/navigation bars.
    // Map exactly into display coordinates; reject scaling or multi-window ambiguity.
    static boolean isExactWindowGeometry(int w,int h,int dw,int dh,int l,int t,int r,int b) {
        return dw>=320 && dh>0 && l>=0 && t>=0 && r<=dw && b<=dh
            && r>l && b>t && w==r-l && h==b-t
            && l<=dw*.05 && r>=dw*.95 && t<=dh*.12 && b>=dh*.90;
    }
    static Hit findInWindow(Pixels pixels,int w,int h,int dw,int dh,int l,int t,int r,int b) {
        return inspectInWindow(pixels,w,h,dw,dh,l,t,r,b).hit;
    }
    static Inspection inspectInWindow(Pixels pixels,int w,int h,int dw,int dh,int l,int t,int r,int b) {
        if(pixels==null || !isExactWindowGeometry(w,h,dw,dh,l,t,r,b))
            return new Inspection(null,"WINDOW_GEOMETRY_INVALID");
        Inspection result=inspect((x,y)->x>=l&&x<r&&y>=t&&y<b?pixels.get(x-l,y-t):0,dw,dh);
        Hit hit=result.hit;
        if(hit!=null && (hit.x<l||hit.x>=r||hit.y<t||hit.y>=b))
            return new Inspection(null,"MATCH_OUTSIDE_WINDOW");
        return result;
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

    static Hit find(Pixels pixels,int w,int h){return inspect(pixels,w,h).hit;}

    static Inspection inspect(Pixels pixels,int w,int h){
        if(pixels==null||w<320||h<w*1.55||h>w*2.65)
            return new Inspection(null,"DISPLAY_GEOMETRY_UNSUPPORTED");
        // Canonical display coordinates, clipped to the floating controls strip.
        int ch=Math.round(h*540f/w),x0=400,x1=540,y0=Math.round(ch*.46f),y1=Math.round(ch*.92f);
        int bw=x1-x0,bh=y1-y0;
        int[][] rgb=new int[bh][bw],sum=new int[bh+1][bw+1];
        boolean[][] p=new boolean[bh][bw],g=new boolean[bh][bw];
        int purpleCount=0,greenCount=0,min=255,max=0;
        for(int y=0;y<bh;y++)for(int x=0;x<bw;x++){
            int c=pixels.get(Math.min(w-1,Math.round((x+x0)*w/540f)),
                Math.min(h-1,Math.round((y+y0)*w/540f)));
            rgb[y][x]=c;
            p[y][x]=purple(c);g[y][x]=green(c);
            if(p[y][x])purpleCount++;
            if(g[y][x])greenCount++;
            int lum=(((c>>16)&255)+((c>>8)&255)+(c&255))/3;
            min=Math.min(min,lum);max=Math.max(max,lum);
            sum[y+1][x+1]=sum[y][x+1]+sum[y+1][x]-sum[y][x]+(p[y][x]?1:0);
        }
        String signal="purple="+purpleCount+",green="+greenCount+",range="+(max-min);
        if(max-min<12)return new Inspection(null,"FLAT_OR_BLANK_CAPTURE;"+signal);
        if(purpleCount<35||greenCount<80)return new Inspection(null,"COLOR_SIGNAL_INSUFFICIENT;"+signal);
        // Multiple supported display/font density sizes; no coordinate-only fallback.
        double[] scales={.65,.78,.90,1.0,1.12,1.25,1.40,1.55,1.70};
        int bx=-1,by=-1,anchored=0,shapeCandidates=0; double best=0,peak=0;
        for(int y=Math.round(ch*.52f);y<Math.round(ch*.85f);y++)for(int x=438;x<=513;x++){
            int ix=x-x0,iy=y-y0;
            if(ix<25||ix+25>=bw||iy<25||iy+25>=bh||p[iy][ix]||!neutral(rgb[iy][ix]))continue;
            int count=sum[iy+23][ix+23]-sum[iy-22][ix+23]-sum[iy+23][ix-22]+sum[iy-22][ix-22];
            if(count<35||count>1550)continue;
            // Check for a separate green compose control, at a variable distance
            // and size below the glyph. A mere purple chat avatar cannot qualify.
            if(!hasGreenAnchor(g,ix,iy,bw,bh))continue;
            anchored++;
            for(double scale:scales){
                int ring=(int)Math.round(18*scale);
                if(ix-ring<0||ix+ring>=bw||iy-ring<0||iy+ring>=bh)continue;
                int surrounds=0;
                if(neutral(rgb[iy][ix-ring]))surrounds++;
                if(neutral(rgb[iy][ix+ring]))surrounds++;
                if(neutral(rgb[iy-ring][ix]))surrounds++;
                if(neutral(rgb[iy+ring][ix]))surrounds++;
                if(surrounds<3)continue;
                int intersection=0,union=0,template=0,observed=0;
                for(int j=0;j<27;j++)for(int i=0;i<27;i++){
                    boolean a=RING[j].charAt(i)=='#';
                    boolean b=p[iy+(int)Math.round((j-13)*scale)][ix+(int)Math.round((i-13)*scale)];
                    if(a)template++;
                    if(b)observed++;
                    if(a&&b)intersection++;
                    if(a||b)union++;
                }
                double score=union==0?0:intersection/(double)union;
                peak=Math.max(peak,score);
                if(score<.58||intersection<template*.67||intersection<observed*.72)continue;
                shapeCandidates++;
                if(bx>=0&&(Math.abs(x-bx)>18||Math.abs(y-by)>18))
                    return new Inspection(null,"AMBIGUOUS_META_GLYPH;"+signal);
                if(score>best){best=score;bx=x;by=y;}
            }
        }
        String detail=signal+",anchors="+anchored+",shape="+shapeCandidates+",score="+Math.round(peak*100);
        return bx<0?new Inspection(null,"META_GLYPH_NOT_MATCHED;"+detail)
            :new Inspection(new Hit(Math.round(bx*w/540f),Math.round(by*w/540f),w,h),"MATCH;"+detail);
    }

    private static boolean hasGreenAnchor(boolean[][] g,int x,int y,int w,int h){
        // Look for a vertically continuous green button centered under the
        // dedicated glyph, with visible left and right flanks.
        for(int offset=-8;offset<=8;offset+=4){
            int cx=x+offset;
            if(cx-14<0||cx+14>=w)continue;
            int run=0;
            for(int dy=32;dy<=125&&y+dy<h;dy+=4){
                boolean pair=g[y+dy][cx-12]&&g[y+dy][cx+12];
                if(pair&&++run>=4)return true;
                if(!pair)run=0;
            }
        }
        return false;
    }
}
