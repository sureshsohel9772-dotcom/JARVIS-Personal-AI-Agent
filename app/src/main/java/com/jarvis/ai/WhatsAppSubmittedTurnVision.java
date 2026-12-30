package com.jarvis.ai;

/** Locate a single complete right-aligned outgoing green message bubble.
 * Used only in the already verified official Meta AI conversation. */
final class WhatsAppSubmittedTurnVision {
    interface Pixels { int color(int x,int y); }
    static final class Bounds {
        final int left,top,right,bottom;
        Bounds(int l,int t,int r,int b){left=l;top=t;right=r;bottom=b;}
    }
    private WhatsAppSubmittedTurnVision(){}
    private static boolean green(int c){
        int r=(c>>16)&255,g=(c>>8)&255,b=c&255;
        return g>=50&&g>r+15&&g>b+7&&(r<125||g>215);
    }
    static Bounds find(Pixels p,int w,int h,int header,int composer){
        if(p==null||w<240||h<=0)return null;
        int lo=Math.max(header, w/4),hi=Math.min(h,composer-w/70);
        if(hi-lo<w*.35)return null;
        int step=Math.max(1,w/360),first=-1,last=-1;
        Bounds result=null;
        for(int y=lo;y<=hi;y+=step){
            boolean row=false;
            if(y<hi){
                int hits=0;
                for(double x:new double[]{.90,.92,.94,.95})
                    if(green(p.color((int)(w*x),y)))hits++;
                row=hits>=3;
            }
            if(row){if(first<0)first=y;last=y;}
            else if(first>=0&&(y-last>w*.018||y+step>hi)){
                int height=last-first+step;
                if(height>=w*.32&&first>lo+step&&last<hi-step){
                    int mid=(first+last)/2,l=w,r=0;
                    for(int dy:new int[]{-height/4,0,height/4}){
                        for(int x=(int)(w*.07);x<(int)(w*.98);x+=step)
                            if(green(p.color(x,mid+dy))){l=Math.min(l,x);r=Math.max(r,x+step);}
                    }
                    if(l>=w*.075&&l<w*.36&&r>=w*.88&&(r-l)>w*.55){
                        // More than one candidate means the screenshot alone
                        // is ambiguous. The node-based path still applies.
                        if(result!=null)return null;
                        result=new Bounds(l,first,r,last+step);
                    }
                }
                first=-1;last=-1;
            }
        }
        return result;
    }
}