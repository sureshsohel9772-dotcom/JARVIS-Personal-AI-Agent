package com.jarvis.ai;

/** Pure visual fallback for the observed cyan circle/white upward arrow.
 * Searches only the fresh composer toolbar region. No fixed taps, no image storage. */
final class ChatGptSendIconDetector {
    interface Pixels { int color(int x, int y); }
    static final class Bounds {
        final int left, top, right, bottom;
        Bounds(int l, int t, int r, int b) { left=l; top=t; right=r; bottom=b; }
    }
    private ChatGptSendIconDetector() {}
    private static boolean cyan(int c) {
        int r=(c>>16)&255, g=(c>>8)&255, b=c&255;
        return r<100 && g>110 && b>175 && b>g && g>r+65;
    }
    private static boolean sendColor(int c, boolean meta) {
        if (!meta) return cyan(c);
        int r=(c>>16)&255, g=(c>>8)&255, b=c&255;
        return r<125 && g>=25 && g<=190 && b>=150 && b>g+35 && b>r+55;
    }
    private static boolean white(int c) {
        return ((c>>16)&255)>220 && ((c>>8)&255)>220 && (c&255)>220;
    }
    private static boolean nearWhite(Pixels pixels, int x, int y, int tolerance) {
        for (int dx=-tolerance; dx<=tolerance; dx++)
            for (int dy=-tolerance; dy<=tolerance; dy++)
                if (white(pixels.color(x+dx,y+dy))) return true;
        return false;
    }
    static Bounds find(Pixels p, int width, int height, int left, int top, int right, int bottom) {
        return find(p,width,height,left,top,right,bottom,false);
    }
    static Bounds findMeta(Pixels p, int width, int height, int left, int top, int right, int bottom) {
        return find(p,width,height,left,top,right,bottom,true);
    }
    private static boolean nearLight(Pixels pixels, int x, int y, int tolerance) {
        for (int dx=-tolerance; dx<=tolerance; dx++)
            for (int dy=-tolerance; dy<=tolerance; dy++) {
                int c=pixels.color(x+dx,y+dy);
                if (((c>>16)&255)>200 && ((c>>8)&255)>200 && (c&255)>200) return true;
            }
        return false;
    }
    /** Visual fallback for WhatsApp / WhatsApp Clone green circular Send button with a contrast paper-plane arrow. */
    static Bounds findWhatsAppMetaSend(Pixels p, int width, int height, int left, int top, int right, int bottom) {
        left=Math.max(0,left); top=Math.max(0,top); right=Math.min(width,right); bottom=Math.min(height,bottom);
        if (right-left<20 || bottom-top<20) return null;
        final int step=2;
        int cols=(right-left)/step, rows=(bottom-top)/step;
        if ((long)cols*rows>250000) return null;
        boolean[] seen=new boolean[cols*rows];
        int[] queue=new int[seen.length];
        Bounds found=null;
        for (int y=0;y<rows;y++) for(int x=0;x<cols;x++) {
            int index=y*cols+x;
            if(seen[index] || !whatsappGreen(p.color(left+x*step,top+y*step))) continue;
            int head=0,tail=0,minX=x,maxX=x,minY=y,maxY=y;
            queue[tail++]=index; seen[index]=true;
            while(head<tail) {
                int a=queue[head++], ax=a%cols, ay=a/cols;
                minX=Math.min(minX,ax); maxX=Math.max(maxX,ax);
                minY=Math.min(minY,ay); maxY=Math.max(maxY,ay);
                for(int d=0;d<4;d++) {
                    int nx=ax+(d==0?1:d==1?-1:0), ny=ay+(d==2?1:d==3?-1:0);
                    if(nx<0||ny<0||nx>=cols||ny>=rows) continue;
                    int ni=ny*cols+nx;
                    if(!seen[ni]&&whatsappGreen(p.color(left+nx*step,top+ny*step))) {
                        seen[ni]=true; queue[tail++]=ni;
                    }
                }
            }
            int w=(maxX-minX+1)*step,h=(maxY-minY+1)*step;
            if(w<Math.max(20,width/40)||w>width/4||h<w*0.72||h>w*1.30
                ||tail<0.42*(w/step)*(h/step)||tail>0.93*(w/step)*(h/step)) continue;
            if(minX==0||minY==0||maxX==cols-1||maxY==rows-1) continue;
            int cx=left+(minX+maxX)*step/2,cy=top+(minY+maxY)*step/2;
            int tol=Math.max(2,w/14);
            // Light theme has a white arrow. Dark theme on current WhatsApp
            // renders a near-black right-pointing paper plane on the green disc.
            // The dark branch matches the actual silhouette, including the
            // left-side notch and surrounding green. A dark mic is not Send.
            int whiteHits=0;
            if(nearLight(p,cx,cy,tol)) whiteHits++;
            if(nearLight(p,cx-w/5,cy-h/6,tol)) whiteHits++;
            if(nearLight(p,cx-w/5,cy+h/6,tol)) whiteHits++;
            if(nearLight(p,cx+w/5,cy,tol)) whiteHits++;
            if(whiteHits<3 && !whatsappDarkPlane(p,cx,cy,w,h)) continue;
            Bounds b=new Bounds(left+minX*step,top+minY*step,left+(maxX+1)*step,top+(maxY+1)*step);
            if(found!=null) return null;
            found=b;
        }
        return found;
    }
    // Normalize to the measured green disc, not to a device-specific screen
    // coordinate. The asymmetric arrow and its green negative space distinguish
    // Send from microphone, camera, blank, checkmark and generic play buttons.
    private static final String[] DARK_SEND_PLANE={
        ".................",
        ".................",
        ".##..............",
        ".####............",
        ".#######.........",
        ".#########.......",
        ".###########.....",
        "....###########..",
        ".......########..",
        "...###########...",
        ".###########.....",
        ".########........",
        ".######..........",
        ".###?............",
        ".#...............",
        ".................",
        "................."
    };
    private static boolean whatsappDarkPlane(Pixels p,int cx,int cy,int w,int h) {
        for(int dy=-1;dy<=1;dy++)for(int dx=-1;dx<=1;dx++){
            int fg=0,bg=0,fgMatch=0,bgMatch=0;
            for(int y=0;y<17;y++)for(int x=0;x<17;x++){
                char expected=DARK_SEND_PLANE[y].charAt(x);
                if(expected=='?')continue;
                int c=p.color(cx+Math.round((x-8+dx)*w/40f),cy+Math.round((y-8+dy)*h/40f));
                if(expected=='#'){
                    fg++;
                    int r=(c>>16)&255,g=(c>>8)&255,b=c&255;
                    if(Math.max(r,Math.max(g,b))<=100)fgMatch++;
                }else{
                    bg++;
                    if(whatsappGreen(c))bgMatch++;
                }
            }
            // A filled triangular play glyph overlaps the plane silhouette
            // but lacks the concave left notch between the two wings.
            boolean notch=whatsappGreen(p.color(cx+Math.round((-4+dx)*w/40f),cy+Math.round(dy*h/40f)))
                &&whatsappGreen(p.color(cx+Math.round((-3+dx)*w/40f),cy+Math.round(dy*h/40f)));
            if(notch&&fgMatch>=fg*.78&&bgMatch>=bg*.90)return true;
        }
        return false;
    }

    /** Restrict lookup to the right-hand action slot at the bottom of the
     * verified multiline composer. All dimensions are physical screen pixels. */
    static Bounds findWhatsAppComposerSend(Pixels p,int w,int h,int cl,int ct,int cr,int cb){
        if(p==null||w<=0||h<=0||cl<0||ct<0||cr>w||cb>h||cr<=cl||cb<=ct)return null;
        int l=Math.max(Math.round(w*.72f),cr-w/12);
        int t=Math.max(0,Math.max(ct-w/12,cb-w/4));
        int b=Math.min(h,cb+w/9);
        Bounds hit=findWhatsAppMetaSend(p,w,h,l,t,w,b);
        if(hit==null)return null;
        int cx=(hit.left+hit.right)/2,cy=(hit.top+hit.bottom)/2,sh=hit.bottom-hit.top;
        if(cx<cr||cy<ct-sh/2||Math.abs(cy-cb)>Math.max(sh,w/10))return null;
        return hit;
    }

    private static boolean whatsappGreen(int c) {
        int r=(c>>16)&255, g=(c>>8)&255, b=c&255;
        return g>120 && r<115 && b<155 && g>r+35 && g>b+15;
    }
    private static Bounds find(Pixels p, int width, int height, int left, int top, int right, int bottom, boolean meta) {
        left=Math.max(0,left); top=Math.max(0,top); right=Math.min(width,right); bottom=Math.min(height,bottom);
        if (right-left<20 || bottom-top<20) return null;
        final int step=2;
        int cols=(right-left)/step, rows=(bottom-top)/step;
        if ((long)cols*rows>250000) return null;
        boolean[] seen=new boolean[cols*rows];
        int[] queue=new int[seen.length];
        Bounds found=null;
        for (int y=0;y<rows;y++) for(int x=0;x<cols;x++) {
            int index=y*cols+x;
            if(seen[index] || !sendColor(p.color(left+x*step,top+y*step),meta)) continue;
            int head=0,tail=0,minX=x,maxX=x,minY=y,maxY=y;
            queue[tail++]=index; seen[index]=true;
            while(head<tail) {
                int a=queue[head++], ax=a%cols, ay=a/cols;
                minX=Math.min(minX,ax); maxX=Math.max(maxX,ax);
                minY=Math.min(minY,ay); maxY=Math.max(maxY,ay);
                for(int d=0;d<4;d++) {
                    int nx=ax+(d==0?1:d==1?-1:0), ny=ay+(d==2?1:d==3?-1:0);
                    if(nx<0||ny<0||nx>=cols||ny>=rows) continue;
                    int ni=ny*cols+nx;
                    if(!seen[ni]&&sendColor(p.color(left+nx*step,top+ny*step),meta)) {
                        seen[ni]=true; queue[tail++]=ni;
                    }
                }
            }
            int w=(maxX-minX+1)*step,h=(maxY-minY+1)*step;
            if(w<Math.max(22,width/35)||w>width/6||h<w*0.75||h>w*1.25
                ||tail<0.45*(w/step)*(h/step)||tail>0.92*(w/step)*(h/step)) continue;
            // Reject cut-off shapes at search boundaries. Check upward arrow: tip,
            // two sloping arms, and vertical stem. A blue/cyan circle alone is not Send.
            if(minX==0||minY==0||maxX==cols-1||maxY==rows-1) continue;
            int cx=left+(minX+maxX)*step/2,cy=top+(minY+maxY)*step/2;
            int tol=Math.max(2,w/14);
            boolean hasTip=meta
                ? (nearLight(p,cx,cy-h/5,tol)||nearLight(p,cx,cy-h/6,tol))
                : nearWhite(p,cx,cy-h/5,tol);
            boolean hasLeftWing=meta
                ? (nearLight(p,cx-w/5,cy-h/20,tol)||nearLight(p,cx-w/6,cy-h/10,tol))
                : nearWhite(p,cx-w/5,cy-h/20,tol);
            boolean hasRightWing=meta
                ? (nearLight(p,cx+w/5,cy-h/20,tol)||nearLight(p,cx+w/6,cy-h/10,tol))
                : nearWhite(p,cx+w/5,cy-h/20,tol);
            boolean hasStem=meta
                ? (nearLight(p,cx,cy+h/6,tol)||nearLight(p,cx,cy+h/8,tol))
                : nearWhite(p,cx,cy+h/6,tol);
            if(!hasTip||!hasLeftWing||!hasRightWing||!hasStem) continue;
            Bounds b=new Bounds(left+minX*step,top+minY*step,left+(maxX+1)*step,top+(maxY+1)*step);
            if(found!=null) return null;
            found=b;
        }
        return found;
    }
}
