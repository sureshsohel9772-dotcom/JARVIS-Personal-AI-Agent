package com.jarvis.ai;

import java.util.ArrayList;
import java.util.List;

/** Screen-relative pixel checks for the native Flow library and detail toolbar.
 * Never guesses a click coordinate without a visible icon. */
final class FlowDownloadVisualControls {
    interface Pixels { int get(int x, int y); }
    private FlowDownloadVisualControls() {}

    private static int gray(Pixels p, int x, int y) {
        int c = p.get(x,y);
        return (((c >> 16) & 255) * 3 + ((c >> 8) & 255) * 6 + (c & 255)) / 10;
    }

    static boolean selectedChip(Pixels p, int w, int h, int l, int t, int r, int b) {
        int margin = Math.max(3, w / 100);
        int y1 = t-margin, y2 = b+margin;
        if (l < 0 || r >= w || r <= l || y1 < 0 || y2 >= h) return false;
        int bright = 0, total = 0;
        for (int x = l; x < r; x += Math.max(2,w/160)) {
            if (gray(p,x,y1) > 205) bright++;
            if (gray(p,x,y2) > 205) bright++;
            total += 2;
        }
        return total > 0 && bright >= total * .85;
    }

    /**
     * Native Flow dark settings sheet: two adjacent, exact OCR ratio labels,
     * selected label is near-white on a slightly lighter dark tile; unselected
     * is gray. Require both independent cues, or a uniquely bright filled chip.
     * Returns 0 for unknown, 1 for landscape and 2 for portrait.
     */
    static int orientationPairSelection(Pixels p, int w, int h, int[] landscape, int[] portrait) {
        if (!orientationPairGeometry(w, h, landscape, portrait)) return 0;
        boolean lightL = selectedChip(p,w,h,landscape[0],landscape[1],landscape[2],landscape[3]);
        boolean lightP = selectedChip(p,w,h,portrait[0],portrait[1],portrait[2],portrait[3]);
        if (lightL != lightP) return lightL ? 1 : 2;
        int[] l = orientationTileTones(p,w,h,landscape), r = orientationTileTones(p,w,h,portrait);
        if (l[0] < 0 || r[0] < 0 || l[0] > 90 || r[0] > 90) return 0;
        if (l[0] >= r[0]+4 && l[1] >= 195 && l[1] >= r[1]+35 && r[1] <= 180) return 1;
        if (r[0] >= l[0]+4 && r[1] >= 195 && r[1] >= l[1]+35 && l[1] <= 180) return 2;
        return 0;
    }

    static boolean orientationPairGeometry(int w, int h, int[] l, int[] r) {
        if (w <= 0 || h <= 0 || l == null || r == null || l.length != 4 || r.length != 4) return false;
        for (int[] a : new int[][]{l,r}) {
            if (a[0]<0 || a[1]<h*.45 || a[2]>=w || a[3]>=h*.96
                || a[2]<=a[0] || a[3]<=a[1] || a[3]-a[1]>h*.065 || a[2]-a[0]>w*.4) return false;
        }
        int lx=(l[0]+l[2])/2, rx=(r[0]+r[2])/2;
        int ly=(l[1]+l[3])/2, ry=(r[1]+r[3])/2;
        return lx<w*.49 && rx>w*.51 && rx-lx>w*.22 && Math.abs(ly-ry)<h*.025;
    }

    private static int[] orientationTileTones(Pixels p,int w,int h,int[] a) {
        int margin=Math.max(4,(a[3]-a[1])/3);
        if (a[1]-margin<0 || a[3]+margin>=h) return new int[]{-1,-1};
        int[] hist=new int[256], bg=new int[256];
        int n=0, m=0;
        for(int x=a[0];x<a[2];x+=2) {
            bg[gray(p,x,a[1]-margin)]++; bg[gray(p,x,a[3]+margin)]++; m+=2;
            for(int y=a[1];y<a[3];y+=2) {hist[gray(p,x,y)]++; n++;}
        }
        if(n==0 || m==0) return new int[]{-1,-1};
        return new int[]{percentile(bg,m,.5), percentile(hist,n,.94)};
    }

    private static int percentile(int[] hist,int n,double q) {
        int sum=0;
        for(int i=0;i<hist.length;i++) {sum+=hist[i]; if(sum>=Math.ceil(n*q)) return i;}
        return 255;
    }

    /** Play badges are white discs with a darker center triangle, on the card's left edge. */
    static List<int[]> playBadges(Pixels p, int w, int h, int tabBottom) {
        List<int[]> matches = new ArrayList<>();
        int radius = Math.max(8, Math.round(w * .019f));
        int step = Math.max(2,w/360);
        int start = Math.max(tabBottom + radius, (int)(h*.12));
        int end = (int)(h*.85);
        for (int col=0; col<2; col++) {
            int minX = (int)(w*(.018 + .5*col)), maxX=(int)(w*(.078 + .5*col));
            for (int y=start; y<end; y+=step) for (int x=minX; x<=maxX; x+=step) {
                if (x-radius*2<0 || x+radius*2>=w || y-radius*2<0 || y+radius*2>=h) continue;
                if (gray(p,x,y)>205) continue; // dark triangle
                int ring=0,edge=0;
                for (int k=0;k<12;k++) {
                    double a=k*Math.PI/6;
                    int dx=(int)Math.round(Math.cos(a)*radius*.68),dy=(int)Math.round(Math.sin(a)*radius*.68);
                    int ox=(int)Math.round(Math.cos(a)*radius*1.27),oy=(int)Math.round(Math.sin(a)*radius*1.27);
                    int inner=gray(p,x+dx,y+dy), outer=gray(p,x+ox,y+oy);
                    if(inner>=220) ring++;
                    if(inner-outer>=28) edge++;
                }
                if (ring<11 || edge<9) continue;
                boolean duplicate=false;
                for (int[] hit:matches) if (Math.abs(hit[0]-x)<radius*2 && Math.abs(hit[1]-y)<radius*2) {duplicate=true;break;}
                if(!duplicate) matches.add(new int[]{x,y,radius});
                if(matches.size()>1) return matches;
            }
        }
        return matches;
    }

    /**
     * Strong screen-pixel fallback for the native 16:9 video detail (Android Compose).
     * A visible ellipsis alone is never sufficient: require its dark toolbar button,
     * aligned back glyph, black player margins, landscape media and the wide Edit bar.
     * This is independent of OCR recognizing "Veo" or accessibility naming the button.
     */
    static int[] landscapeDetailOverflow(Pixels p, int w, int h) {
        if (w<300 || h<w*1.7 || h>w*3.4) return null;
        int[] hit=detailOverflow(p,w,h,(int)(h*.075),(int)(h*.11));
        if (hit==null) return null;
        int cx=hit[0],cy=hit[1],dx=(int)(w*.033),dy=(int)(w*.039);
        if (cx<w*.80 || cx>w*.95 || cy<h*.05 || cy>h*.12
            || cy-dy<0 || cy+dy>=h || cx-dx<0 || cx+dx>=w) return null;
        for (int[] q:new int[][]{{cx-dx,cy},{cx+dx,cy},{cx,cy-dy},{cx,cy+dy}}) {
            int g=gray(p,q[0],q[1]); if(g<9 || g>65) return null;
        }
        // Left navigation arrow must be a compact bright glyph aligned with the ellipsis.
        int l=w,r=0,t=h,b=0,n=0;
        for(int y=Math.max(0,cy-(int)(w*.035));y<Math.min(h,cy+(int)(w*.035));y++)
            for(int x=(int)(w*.04);x<(int)(w*.15);x++) if(gray(p,x,y)>185) {
                l=Math.min(l,x);r=Math.max(r,x);t=Math.min(t,y);b=Math.max(b,y);n++;
            }
        if(n<w*w*.000045 || r-l<w*.02 || r-l>w*.065 || b-t<w*.02 || b-t>w*.065
            || Math.abs((t+b)/2-cy)>w*.016) return null;
        // A popup or library grid occupying the upper margin must not get an overflow tap.
        int black=0,total=0;
        for(int y=(int)(h*.15);y<(int)(h*.31);y+=Math.max(4,w/45))
            for(int x=(int)(w*.48);x<(int)(w*.97);x+=Math.max(4,w/45)) {
                if(gray(p,x,y)<9) black++;total++;
            }
        if(total==0 || black<total*.94) return null;
        // The recording has a full-width landscape player centred above the edit bar.
        int mid=(int)(h*.49),in=0,out=0;
        // A transition, dark infographic panel or scrubber may cover one interior row.
        // Require a bright full-width media band in one of three rows, rather than one
        // arbitrary scan line; the static surrounding chrome/margins remain mandatory.
        for(int offset:new int[]{-(int)(w*.105),0,(int)(w*.105)}) {
            int row=0;
            for(double frac:new double[]{.08,.22,.38,.62,.78,.92})
                if(gray(p,(int)(w*frac),mid+offset)>40) row++;
            in=Math.max(in,row);
        }
        for(double frac:new double[]{.08,.22,.38,.62,.78,.92}) {
            int x=(int)(w*frac);
            if(gray(p,x,mid-(int)(w*.36))<12) out++;
            if(gray(p,x,mid+(int)(w*.36))<12) out++;
        }
        if(in<4 || out<11) return null;
        // The wide, rounded Edit action has a dark fill and a compact bright center label.
        int step=Math.max(2,w/100),run=0,best=0,barY=0;
        for(int y=(int)(h*.85);y<(int)(h*.95);y+=step) {
            boolean row=gray(p,(int)(w*.012),y)<10 && gray(p,(int)(w*.988),y)<10;
            for(double frac:new double[]{.14,.25,.75,.86}) {
                int g=gray(p,(int)(w*frac),y);row &= g>=9 && g<=65;
            }
            run=row?run+step:0;
            if(run>best){best=run;barY=y;}
        }
        if(best<w*.065) return null;
        int bright=0;
        for(int y=Math.max(0,barY-best);y<=barY;y+=2)
            for(int x=(int)(w*.39);x<(int)(w*.61);x+=2) if(gray(p,x,y)>185) bright++;
        return bright>=w*.025 ? hit : null;
    }

    /** Three vertically aligned bright dots within the model-header toolbar, not the library. */
    static int[] detailOverflow(Pixels p, int w, int h, int modelTop, int modelBottom) {
        int spacing=Math.max(6,Math.round(w*.014f)), side=Math.max(4,Math.round(w*.009f));
        int start=Math.max((int)(h*.04),modelTop-(int)(h*.065));
        int end=Math.min((int)(h*.13),modelBottom+(int)(h*.01));
        int[] hit=null;
        for(int y=start+spacing; y<end-spacing;y+=Math.max(1,w/540)) {
            for(int x=(int)(w*.83);x<(int)(w*.98);x+=Math.max(1,w/540)) {
                if(gray(p,x,y)<205 || gray(p,x,y-spacing)<205 || gray(p,x,y+spacing)<205) continue;
                if(gray(p,x,y-spacing/2)>100 || gray(p,x,y+spacing/2)>100) continue;
                boolean dark=true;
                for(int d=-spacing;d<=spacing;d+=spacing) {
                    if(gray(p,x-side,y+d)>100 || gray(p,x+side,y+d)>100) dark=false;
                }
                if(!dark) continue;
                if(hit!=null && (Math.abs(hit[0]-x)>side || Math.abs(hit[1]-y)>side)) return null;
                if(hit==null) hit=new int[]{x,y,Math.max(spacing*2,side*2)};
            }
        }
        return hit;
    }
}
