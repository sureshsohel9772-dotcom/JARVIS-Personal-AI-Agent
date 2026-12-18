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
                if(maxX-minX>width*.48 && last-start>width*.08 && last-start<width*.55 && count>width/step*3) {
                    if(found!=null)return null;
                    found=new ChatGptSendIconDetector.Bounds(minX,start,maxX,last);
                }
                start=-1;minX=width;maxX=0;count=0;
            }
            if(start<0)start=y;
            last=y;minX=Math.min(minX,rowMin);maxX=Math.max(maxX,rowMax);count+=rowCount;
        }
        if(start>=0 && maxX-minX>width*.48 && last-start>width*.08 && last-start<width*.55 && count>width/step*3) {
            if(found!=null)return null;
            found=new ChatGptSendIconDetector.Bounds(minX,start,maxX,last);
        }
        return found;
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
