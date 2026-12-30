package com.jarvis.ai;

/** Detect fully visible, white 16:9 artwork cards after a confirmed prompt.
 * Never treats a clipped top strip, the composer or keyboard as a complete card. */
final class WhatsAppImageCardBounds {
    interface Pixels { int color(int x,int y); }
    static final class Bounds {
        final int left,top,right,bottom;
        Bounds(int l,int t,int r,int b){left=l;top=t;right=r;bottom=b;}
    }
    private WhatsAppImageCardBounds(){}
    private static boolean white(int c){return ((c>>16)&255)>218&&((c>>8)&255)>218&&(c&255)>218;}
    static Bounds find(Pixels p,int w,int h,int top,int bottom){
        if(p==null||w<240||h<=0)return null;
        top=Math.max(0,top);bottom=Math.min(h,bottom);
        if(bottom-top<w*.40)return null;
        int step=Math.max(1,w/360),start=-1,last=-1;
        Bounds hit=null;
        for(int y=top;y<=bottom;y+=step){
            boolean row=false;
            if(y<bottom){
                int bright=0;
                for(double x:new double[]{.075,.095,.82,.86,.90})
                    if(white(p.color(Math.min(w-1,(int)(w*x)),y)))bright++;
                row=bright>=4;
            }
            if(row){
                if(start<0)start=y;
                last=y;
            }else if(start>=0&&(y-last>w*.013||y+step>bottom)){
                int runH=last-start+step;
                if(start>top+step&&last<bottom-step && runH>=w*.41&&runH<=w*.60){
                    int mid=(start+last)/2,l=w,r=0;
                    // A white rectangular background should extend to both edges
                    // throughout the card. Sample several rows to recover the border.
                    for(int dy:new int[]{-runH/4,0,runH/4}){
                        int yy=mid+dy,left=-1,right=-1;
                        for(int x=(int)(w*.025);x<(int)(w*.96);x+=step)if(white(p.color(x,yy))){
                            if(left<0)left=x;right=x+step;
                        }
                        if(left>=0){l=Math.min(l,left);r=Math.max(r,right);}
                    }
                    int width=r-l;double ratio=width/(double)runH;
                    if(l>=0&&l<w*.15&&r>w*.76&&r<=w&&ratio>=1.62&&ratio<=1.94){
                        if(hit!=null)return null;
                        hit=new Bounds(l,start,r,last+step);
                    }
                }
                start=-1;last=-1;
            }
        }
        return hit;
    }
}