package com.jarvis.ai;

/** Match the isolated down-arrow in a floating circular control above the composer. */
final class ChatGptBottomIconDetector {
    private ChatGptBottomIconDetector() {}
    interface Pixels { int color(int x, int y); }
    private static int luma(int c) {
        return (((c >> 16) & 255) * 3 + ((c >> 8) & 255) * 6 + (c & 255)) / 10;
    }
    private static boolean dark(Pixels p,int x,int y) { return luma(p.color(x,y)) < 95; }
    private static boolean light(Pixels p,int x,int y) { return luma(p.color(x,y)) > 175; }
    private static boolean nearbyDark(Pixels p,int x,int y,int tol) {
        for(int dx=-tol;dx<=tol;dx++) for(int dy=-tol;dy<=tol;dy++)
            if(dark(p,x+dx,y+dy)) return true;
        return false;
    }
    static ChatGptSendIconDetector.Bounds find(Pixels p,int width,int height,int composerTop) {
        // The control is centered horizontally, floating immediately above input.
        // Require a verified arrow shape plus an isolated light circular backing.
        if(width<200 || composerTop<width/3 || composerTop>height) return null;
        int left=width*43/100,right=width*57/100;
        int top=Math.max(1,composerTop-width*29/100),bottom=Math.min(height-1,composerTop-width/40);
        int step=2,cols=(right-left)/step,rows=(bottom-top)/step;
        if(cols<1||rows<1||(long)cols*rows>150000) return null;
        boolean[] seen=new boolean[cols*rows];
        int[] queue=new int[seen.length];
        ChatGptSendIconDetector.Bounds found=null;
        for(int y=0;y<rows;y++) for(int x=0;x<cols;x++){
            int index=y*cols+x;
            if(seen[index]||!dark(p,left+x*step,top+y*step))continue;
            int head=0,tail=0,minX=x,maxX=x,minY=y,maxY=y;
            queue[tail++]=index;seen[index]=true;
            while(head<tail){
                int n=queue[head++],nx=n%cols,ny=n/cols;
                minX=Math.min(minX,nx);maxX=Math.max(maxX,nx);
                minY=Math.min(minY,ny);maxY=Math.max(maxY,ny);
                for(int dir=0;dir<4;dir++){
                    int xx=nx+(dir==0?1:dir==1?-1:0),yy=ny+(dir==2?1:dir==3?-1:0);
                    if(xx<0||xx>=cols||yy<0||yy>=rows)continue;
                    int ni=yy*cols+xx;
                    if(!seen[ni]&&dark(p,left+xx*step,top+yy*step)){
                        seen[ni]=true;queue[tail++]=ni;
                    }
                }
            }
            int w=(maxX-minX+1)*step,h=(maxY-minY+1)*step;
            if(w<Math.max(12,width/48)||w>width/13||h<w*.72||h>w*1.45
                ||minX==0||minY==0||maxX==cols-1||maxY==rows-1)continue;
            if(tail<.12*(w/step)*(h/step)||tail>.65*(w/step)*(h/step))continue;
            int cx=left+(minX+maxX)*step/2,cy=top+(minY+maxY)*step/2;
            if(Math.abs(cx-width/2)>width/38)continue;
            int tol=Math.max(2,w/10);
            // Downward arrow: shaft, lower tip, left and right upward wings.
            if(!nearbyDark(p,cx,cy-h*2/5,tol)||!nearbyDark(p,cx,cy,tol)
                ||!nearbyDark(p,cx,cy+h*2/5,tol)
                ||!nearbyDark(p,cx-w*2/5,cy,tol)||!nearbyDark(p,cx+w*2/5,cy,tol)
                ||!nearbyDark(p,cx-w/4,cy+h/4,tol)||!nearbyDark(p,cx+w/4,cy+h/4,tol)
                ||nearbyDark(p,cx-w/4,cy-h/4,Math.max(1,tol/2))
                ||nearbyDark(p,cx+w/4,cy-h/4,Math.max(1,tol/2)))continue;
            // Empty upper corners and clear space around the glyph prevent matching
            // arbitrary letters in answer content or an upward arrow.
            if(!light(p,cx-w*2/5,cy-h*2/5)||!light(p,cx+w*2/5,cy-h*2/5)
                ||!light(p,cx-w*2/5,cy+h*2/5)||!light(p,cx+w*2/5,cy+h*2/5))continue;
            int radius=Math.max(w,h)*13/10;
            if(cx-radius<0||cx+radius>=width||cy-radius<0||cy+radius>=height)continue;
            int safe=0,contrast=0;
            for(int i=0;i<12;i++){
                double angle=i*Math.PI/6;
                int ix=cx+(int)(radius*.75*Math.cos(angle)),iy=cy+(int)(radius*.75*Math.sin(angle));
                int ox=cx+(int)(radius*1.25*Math.cos(angle)),oy=cy+(int)(radius*1.25*Math.sin(angle));
                if(ox<0||ox>=width||oy<0||oy>=height)continue;
                if(light(p,ix,iy))safe++;
                if(Math.abs(luma(p.color(ix,iy))-luma(p.color(ox,oy)))>=4)contrast++;
            }
            if(safe<11||contrast<3)continue;
            ChatGptSendIconDetector.Bounds b=new ChatGptSendIconDetector.Bounds(cx-w/2,cy-h/2,cx+w/2,cy+h/2);
            if(found!=null)return null;
            found=b;
        }
        return found;
    }
}
