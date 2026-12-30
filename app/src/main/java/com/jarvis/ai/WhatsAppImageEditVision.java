package com.jarvis.ai;

/** Layout evidence for WhatsApp's Meta AI Image edit screen (not the
 * conventional downloadable media viewer). Header identity is separately
 * verified by exact cropped OCR; no forward/share action is authorized. */
final class WhatsAppImageEditVision {
    interface Pixels { int color(int x,int y); }
    static final class Hit {
        final int x,y,left,top,right,bottom;
        Hit(int x,int y,int l,int t,int r,int b){this.x=x;this.y=y;left=l;top=t;right=r;bottom=b;}
    }
    private WhatsAppImageEditVision(){}
    static boolean saveLabel(String value){
        String v=value==null?"":value.trim().toLowerCase(java.util.Locale.ROOT).replaceAll("\\s+"," ");
        return v.equals("save")||v.equals("save copy")||v.equals("save a copy")||v.equals("save image")||v.equals("save to device")
            ||v.equals("save to gallery")||v.equals("download")||v.equals("download image")
            ||v.equals("डाउनलोड")||v.equals("इमेज सेव करें");
    }
    static boolean headerTitle(String title){
        return title!=null&&title.trim().equalsIgnoreCase("Image edit");
    }
    static boolean headerSubtitle(String value){
        String subtitle=value==null?"":value.replaceFirst("^[^\\p{L}]+","").trim();
        return subtitle.equalsIgnoreCase("Meta AI")||subtitle.equalsIgnoreCase("Meta Al");
    }
    static boolean exactHeader(String title,String subtitle){
        return headerTitle(title)&&headerSubtitle(subtitle);
    }
    private static int gray(int c){return (((c>>>16)&255)*3+((c>>>8)&255)*6+(c&255))/10;}
    private static int at(Pixels p,int w,int h,int x,int y){
        return gray(p.color(Math.max(0,Math.min(w-1,Math.round(x*w/360f))),
            Math.max(0,Math.min(h-1,Math.round(y*w/360f)))));
    }
    private static boolean bright(Pixels p,int w,int h,int x,int y){return at(p,w,h,x,y)>175;}
    static Hit find(Pixels p,int w,int h){
        if(p==null||w<240||h<w*1.4)return null;
        WhatsAppImageCardBounds.Bounds card=artwork(p,w,h);
        if(card==null||card.left>w*.08||card.right<w*.91||card.right-card.left<w*.85)return null;
        // Three separate vertical white dots in the upper-right toolbar.
        // The forward arrow at x~275 is deliberately excluded.
        int bx=-1,by=-1,best=0;
        for(int x=310;x<=340;x++)for(int y=46;y<=80;y++)for(int gap=4;gap<=7;gap++){
            int score=0;boolean valid=true;
            for(int k=-1;k<=1;k++){
                int yy=y+k*gap,n=0;
                for(int dx=-1;dx<=1;dx++)for(int dy=-1;dy<=1;dy++)
                    if(bright(p,w,h,x+dx,yy+dy))n++;
                if(n<3){valid=false;break;}score+=n;
            }
            if(!valid||(bright(p,w,h,x,y-gap/2)&&bright(p,w,h,x,y-(gap+1)/2))
                ||(bright(p,w,h,x,y+gap/2)&&bright(p,w,h,x,y+(gap+1)/2)))continue;
            for(int dx:new int[]{-5,5})for(int dy:new int[]{-gap,0,gap})
                if(bright(p,w,h,x+dx,y+dy))valid=false;
            if(!valid)continue;
            if(bx>=0&&(Math.abs(bx-x)>6||Math.abs(by-y)>6))return null;
            if(score>best){best=score;bx=x;by=y;}
        }
        if(best<11)return null;
        // Dark editor letterbox above and below the separate artwork.
        for(int x:new int[]{w/8,w*7/8}){
            if(gray(p.color(x,card.top-w/12))>90||gray(p.color(x,card.bottom+w/12))>90)return null;
        }
        return new Hit(Math.round(bx*w/360f),Math.round(by*w/360f),card.left,card.top,card.right,card.bottom);
    }

    /** The editor has a centered inset card, whose vertical position is
     * above screen center. Recover the white side margins instead of
     * counting the Discover tiles or full-screen-width letterbox. */
    static WhatsAppImageCardBounds.Bounds artwork(Pixels p,int w,int h){
        if(p==null||w<240||h<w*1.4)return null;
        int step=Math.max(1,w/360),start=-1,last=-1;
        WhatsAppImageCardBounds.Bounds result=null;
        int top=Math.round(w*.36f),bot=Math.min(Math.round(h*.68f),Math.round(w*1.52f));
        for(int y=top;y<=bot;y+=step){
            int n=0;
            if(y<bot)for(double frac:new double[]{.06,.075,.925,.94})
                if(gray(p.color((int)(w*frac),y))>218)n++;
            if(n>=3){if(start<0)start=y;last=y;}
            else if(start>=0&&(y-last>w*.018||y+step>bot)){
                int ht=last-start+step;
                if(ht>=w*.45&&ht<=w*.60&&start>top+step&&last<bot-step){
                    int l=w,r=0,mid=(start+last)/2;
                    for(int yy:new int[]{mid-ht/4,mid,mid+ht/4}){
                        int rowL=-1,rowR=-1;
                        for(int x=step;x<w-step;x+=step)if(gray(p.color(x,yy))>218){
                            if(rowL<0)rowL=x;rowR=x+step;
                        }
                        if(rowL>=0){l=Math.min(l,rowL);r=Math.max(r,rowR);}
                    }
                    double ratio=(r-l)/(double)ht;
                    if(l>=w*.015&&r<=w*.985&&ratio>1.62&&ratio<1.94){
                        if(result!=null)return null;
                        result=new WhatsAppImageCardBounds.Bounds(l,start,r,last+step);
                    }
                }
                start=-1;last=-1;
            }
        }
        return result;
    }

    static boolean same(Hit a,Hit b,int w){
        if(a==null||b==null)return false;
        int t=Math.max(4,w/100);
        return Math.abs(a.x-b.x)<=t&&Math.abs(a.y-b.y)<=t
            &&Math.abs(a.top-b.top)<=t&&Math.abs(a.bottom-b.bottom)<=t
            &&Math.abs(a.left-b.left)<=t&&Math.abs(a.right-b.right)<=t;
    }
}
