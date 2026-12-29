package com.jarvis.ai;

/** Match the white down-arrow into a tray immediately left of the verified Share control. */
final class MetaAiDownloadIconDetector {
    private MetaAiDownloadIconDetector() {}
    interface Pixels { int color(int x, int y); }
    private static int luma(int c) { return (((c>>16)&255)*3+((c>>8)&255)*6+(c&255))/10; }
    private static boolean nearWhite(Pixels p,int x,int y,int t) {
        for(int i=-t;i<=t;i++) for(int j=-t;j<=t;j++)
            if(luma(p.color(x+i,y+j))>215) return true;
        return false;
    }
    /** The project's navy/cyan infographic has a broad color band below the submitted prompt.
     * A small icon, a text-only response or ambiguous multiple bands must not be tapped. */
    static ChatGptSendIconDetector.Bounds findInfographic(Pixels p,int width,int height,int promptBottom,int composerTop) {
        if(width<240 || promptBottom<0 || composerTop>height || composerTop-promptBottom<width/7) return null;
        int step=Math.max(2,width/240), start=-1,last=-1,minX=width,maxX=0,count=0;
        ChatGptSendIconDetector.Bounds found=null;
        for(int y=promptBottom+step;y<composerTop;y+=step) {
            int rowCount=0,rowMin=width,rowMax=0;
            for(int x=width/30;x<width-width/30;x+=step) {
                int c=p.color(x,y),r=(c>>16)&255,g=(c>>8)&255,b=c&255;
                if((r<140 && b>r+45 && b>g+10) || (r<100 && g>r+45 && b>r+60)) {
                    rowCount++;rowMin=Math.min(rowMin,x);rowMax=Math.max(rowMax,x);
                }
            }
            if(rowCount<Math.max(8,width/step/25)) continue;
            if(start>=0 && y-last>width/14) {
                if(isInfographicBand(width,step,minX,maxX,start,last,count)) {
                    if(found!=null)return null;
                    found=new ChatGptSendIconDetector.Bounds(minX,start,maxX,last);
                }
                start=-1;minX=width;maxX=0;count=0;
            }
            if(start<0)start=y;
            last=y;minX=Math.min(minX,rowMin);maxX=Math.max(maxX,rowMax);count+=rowCount;
        }
        if(start>=0 && isInfographicBand(width,step,minX,maxX,start,last,count)) {
            if(found!=null)return null;
            found=new ChatGptSendIconDetector.Bounds(minX,start,maxX,last);
        }
        return found;
    }
    /**
     * Meta AI can return one centered illustration on a wide white canvas.
     * In the Scene 3 device capture the colored artwork occupies only 38%
     * of screen width, despite the complete image being ready. Keep the
     * original wide-band rule, and accept a substantial centered narrow band
     * only: never a small icon, isolated line of text, or side decoration.
     * The caller must independently prove the exact outgoing prompt and
     * bound this search to its response, before and after the screenshot.
     */
    private static boolean isInfographicBand(int width,int step,int minX,int maxX,
            int start,int last,int count) {
        int w=maxX-minX,h=last-start;
        if(w>width*.48 && h>width*.08 && h<width*.55 && count>width/step*3) return true;
        if(w<width*.25 || w>width*.48 || h<width*.16 || h>=width*.55) return false;
        double center=(minX+maxX)/2.0;
        if(center<width*.35 || center>width*.65 || count<width/step*4) return false;
        // A substantial 2-D cluster, not a row of colored UI text.
        double density=(double)count*step*step/((double)w*h);
        return density>=.075 && density<=.85 && w>=h*.45 && w<=h*2.6;
    }

    /** Fullscreen viewer variant with X on the left and Download alone on the right.
     * Requires the paired controls, dark toolbar and a broad bright artwork region.
     * These are measured shapes, not a fixed-coordinate tap. */
    static ChatGptSendIconDetector.Bounds findStandalone(Pixels p,int width,int height) {
        if(width<240 || height<width*1.25) return null;
        // Verify dark fullscreen background around the artwork and a bright, wide
        // middle image (the workflow's pale 16:9 infographic).
        int bright=0, dark=0;
        for(int i=1;i<=9;i++) {
            int x=width*i/10;
            if(luma(p.color(x,height/2))>155) bright++;
            if(luma(p.color(x,height/2-width/10))>155) bright++;
            if(luma(p.color(x,height/2+width/10))>155) bright++;
            if(luma(p.color(x,height/4))<65) dark++;
            if(luma(p.color(x,height*3/4))<65) dark++;
        }
        if(bright<17 || dark<16) return null;
        int step=Math.max(2,width/220),bestX=0,bestY=0,bestR=0,bestScore=0;
        for(int r=Math.max(12,width*4/100);r<=width*6/100;r+=step) {
            for(int y=width*9/100;y<=width*25/100;y+=step) {
                for(int x=width*84/100;x<=width*95/100;x+=step) {
                    if(x+r+2>=width || y-r-2<0 || y+r>=height) continue;
                    int left=width-x;
                    if(left-r-2<0) continue;
                    int t=Math.max(2,r/12);
                    // Both glyphs must be present on distinct dark circular buttons.
                    if(!darkButton(p,x,y,r) || !darkButton(p,left,y,r)) continue;
                    if(!nearWhite(p,left,y,t)) continue;
                    boolean close=true;
                    for(int i:new int[]{-29,29}) {
                        if(!nearWhite(p,left+r*i/100,y+r*i/100,t)
                            || !nearWhite(p,left+r*i/100,y-r*i/100,t)) close=false;
                    }
                    if(!close || !nearWhite(p,x,y-r*40/100,t)) continue;
                    int[][] points={{0,-40},{0,-15},{0,12},{-18,-5},{18,-5},
                        {-39,13},{39,13},{-35,34},{0,37},{35,34}};
                    int score=0;
                    for(int[] a:points) if(nearWhite(p,x+r*a[0]/100,y+r*a[1]/100,t)) score++;
                    if(score<9) continue;
                    if(bestScore>0 && (Math.abs(x-bestX)>r || Math.abs(y-bestY)>r)) return null;
                    if(score>bestScore){bestScore=score;bestX=x;bestY=y;bestR=r;}
                }
            }
        }
        return bestScore==0?null:new ChatGptSendIconDetector.Bounds(bestX-bestR,bestY-bestR,bestX+bestR,bestY+bestR);
    }

    private static boolean darkButton(Pixels p,int x,int y,int r) {
        int inside=luma(p.color(x,y-r*70/100)),outside=luma(p.color(x,y-r*115/100));
        if(inside<9 || inside>85 || outside>55 || inside-outside<7) return false;
        int dark=0;
        for(int i=0;i<12;i++){
            double a=i*Math.PI/6;
            if(luma(p.color(x+(int)(r*.72*Math.cos(a)),y+(int)(r*.72*Math.sin(a))))<85)dark++;
        }
        return dark>=11;
    }

    /** Recognize the actual X glyph only alongside the verified Share + Download toolbar.
     * Coordinates are searched from live pixels and never hardcoded for a device. */
    static ChatGptSendIconDetector.Bounds findViewerClose(Pixels p,int width,int height,
        int shareLeft,int shareTop,int shareRight,int shareBottom) {
        if (find(p,width,height,shareLeft,shareTop,shareRight,shareBottom)==null) return null;
        int sy=(shareTop+shareBottom)/2,step=Math.max(2,width/220);
        int bx=0,by=0,br=0,best=0;
        for(int r=Math.max(12,width*4/100);r<=width*6/100;r+=step) {
            for(int y=sy-width/45;y<=sy+width/45;y+=step) {
                for(int x=width*5/100;x<=width*18/100;x+=step) {
                    if(x-r*115/100<1 || x+r>=width || y-r*115/100<1 || y+r>=height) continue;
                    if(!darkButton(p,x,y,r)) continue;
                    int t=Math.max(2,r/12), score=0;
                    for(int n:new int[]{-34,-20,0,20,34}) {
                        int off=r*n/100;
                        if(nearWhite(p,x+off,y+off,t)) score++;
                        if(nearWhite(p,x+off,y-off,t)) score++;
                    }
                    if(score<10) continue;
                    // X is diagonal, not a plus sign, download, or arrow.
                    if(nearWhite(p,x,y-r*33/100,t) || nearWhite(p,x+r*33/100,y,t)) continue;
                    if(best>0 && (Math.abs(x-bx)>r || Math.abs(y-by)>r)) return null;
                    if(score>best){best=score;bx=x;by=y;br=r;}
                }
            }
        }
        return best==0?null:new ChatGptSendIconDetector.Bounds(bx-br,by-br,bx+br,by+br);
    }

    static ChatGptSendIconDetector.Bounds find(Pixels p, int width, int height,
        int shareLeft,int shareTop,int shareRight,int shareBottom) {
        if(width<240 || height<400 || shareLeft<width*.65 || shareBottom>height*.22
            || shareRight<=shareLeft || shareBottom<=shareTop) return null;
        int sy=(shareTop+shareBottom)/2, sx=(shareLeft+shareRight)/2;
        int step=Math.max(2,width/220);
        int bestX=0,bestY=0,bestR=0,bestScore=0;
        for(int r=Math.max(12,width*4/100);r<=width*6/100;r+=step) {
            for(int y=sy-width/45;y<=sy+width/45;y+=step) {
                for(int x=Math.max(r+2,sx-width*25/100);x<=sx-width*9/100;x+=step) {
                    if(x+r>=shareLeft || y-r<2 || y+r>=height-2) continue;
                    int t=Math.max(2,r/12);
                    int[][] points={{0,-40},{0,-15},{0,12},{-18,-5},{18,-5},
                        {-39,13},{39,13},{-35,34},{0,37},{35,34}};
                    int score=0;
                    for(int[] a:points) if(nearWhite(p,x+r*a[0]/100,y+r*a[1]/100,t)) score++;
                    if(score<9) continue;
                    // Arrow/tray must be on the dark circular viewer button, never a white page or Share.
                    int dark=0;
                    for(int i=0;i<12;i++) {
                        double a=i*Math.PI/6;
                        if(luma(p.color(x+(int)(r*.72*Math.cos(a)),y+(int)(r*.72*Math.sin(a))))<85) dark++;
                    }
                    if(dark<11 || luma(p.color(x-r/2,y-r/2))>85
                        || luma(p.color(x+r/2,y-r/2))>85) continue;
                    if(bestScore>0 && Math.abs(x-bestX)>r) return null;
                    if(score>bestScore) { bestScore=score;bestX=x;bestY=y;bestR=r; }
                }
            }
        }
        return bestScore==0?null:new ChatGptSendIconDetector.Bounds(bestX-bestR,bestY-bestR,bestX+bestR,bestY+bestR);
    }
}
