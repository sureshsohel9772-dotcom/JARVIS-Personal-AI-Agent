package com.jarvis.ai;

import java.util.ArrayList;
import java.util.List;

/**
 * Finds safely separable artwork groups on a pale infographic. Geometry only:
 * it never recognizes, rewrites or regenerates the source text.
 */
final class InfographicLayerPlan {
    static final String STYLE = "REGION_REVEAL_V2";
    private static final int MAX_LAYERS = 10;
    static final class Box {
        final int left, top, right, bottom;
        Box(int l,int t,int r,int b){left=l;top=t;right=r;bottom=b;}
        int width(){return right-left;}
        int height(){return bottom-top;}
    }
    static final class Motion {
        final float scale, dx, dy, alpha, reveal;
        Motion(float s,float x,float y,float a,float r){scale=s;dx=x;dy=y;alpha=a;reveal=r;}
    }
    final int width,height;
    final List<Box> layers;
    final Box blankPatch;
    private InfographicLayerPlan(int w,int h,List<Box> regions,Box blank){
        width=w;height=h;layers=regions;blankPatch=blank;
    }

    static InfographicLayerPlan analyze(int[] pixels,int w,int h) {
        if(w<32||h<18||pixels==null||pixels.length!=w*h)throw new IllegalArgumentException("Invalid image sample");
        int[] sum=new int[(w+1)*(h+1)];
        for(int y=0;y<h;y++){
            int row=0;
            for(int x=0;x<w;x++){
                int c=pixels[y*w+x],r=(c>>16)&255,g=(c>>8)&255,b=c&255;
                int lo=Math.min(r,Math.min(g,b)), hi=Math.max(r,Math.max(g,b));
                // Faint neutral dots are background; colored line art and dark glyphs are ink.
                if(lo<178||(lo<226&&hi-lo>27))row++;
                sum[(y+1)*(w+1)+x+1]=sum[y*(w+1)+x+1]+row;
            }
        }
        Finder f=new Finder(sum,w,h);
        List<Box> boxes=new ArrayList<>();
        Box whole=new Box(0,0,w,h);
        if(f.count(whole)>0)f.split(whole,boxes,MAX_LAYERS);
        // No inferred content means the full artwork gets a single gentle reveal.
        if(boxes.isEmpty())boxes.add(whole);
        return new InfographicLayerPlan(w,h,boxes,f.cleanPatch());
    }

    private static final class Finder{
        final int[] s;final int w,h,stride;
        Finder(int[] s,int w,int h){this.s=s;this.w=w;this.h=h;stride=w+1;}
        int count(Box b){return s[b.bottom*stride+b.right]-s[b.top*stride+b.right]-s[b.bottom*stride+b.left]+s[b.top*stride+b.left];}
        Box trim(Box b){
            int l=b.left,t=b.top,r=b.right,d=b.bottom;
            while(l+1<r&&count(new Box(l,t,l+1,d))==0)l++;
            while(r>l+1&&count(new Box(r-1,t,r,d))==0)r--;
            while(t+1<d&&count(new Box(l,t,r,t+1))==0)t++;
            while(d>t+1&&count(new Box(l,d-1,r,d))==0)d--;
            // Keep anti-aliased strokes, soft shadows and padding with each group.
            return new Box(Math.max(b.left,l-4),Math.max(b.top,t-4),
                Math.min(b.right,r+4),Math.min(b.bottom,d+4));
        }
        void split(Box b,List<Box> out,int budget){
            if(count(b)==0)return;
            Box c=trim(b);
            if(budget<=1){out.add(c);return;}
            int best=-1;boolean horizontal=false;double score=0;
            // A gap must contain no foreground for at least 8 sample pixels.
            // Keep shallow rows together: never partition words by vertical whitespace.
            for(boolean alongY:new boolean[]{true,false}){
                if(!alongY&&c.height()<h/5)continue;
                int lo=alongY?c.top:c.left,hi=alongY?c.bottom:c.right;
                int min=alongY?Math.max(9,h/18):Math.max(22,w/12);
                int start=-1;
                for(int axis=lo;axis<=hi;axis++){
                    boolean empty=axis<hi&&count(alongY?new Box(c.left,axis,c.right,axis+1):new Box(axis,c.top,axis+1,c.bottom))==0;
                    if(empty){if(start<0)start=axis;continue;}
                    if(start>=0){
                        int gap=axis-start,mid=(axis+start)/2;
                        if(gap>=8&&mid-lo>=min&&hi-mid>=min){
                            double balance=1-Math.abs((mid-lo)/(double)(hi-lo)-.5);
                            double value=gap*balance*(alongY?1.28:1.0);
                            if(value>score){score=value;best=mid;horizontal=alongY;}
                        }
                        start=-1;
                    }
                }
            }
            if(best<0){out.add(c);return;}
            Box a=horizontal?new Box(c.left,c.top,c.right,best):new Box(c.left,c.top,best,c.bottom);
            Box z=horizontal?new Box(c.left,best,c.right,c.bottom):new Box(best,c.top,c.right,c.bottom);
            if(count(a)==0||count(z)==0){out.add(c);return;}
            int aBudget=Math.max(1,Math.min(budget-1,Math.round(budget*count(a)/(float)(count(a)+count(z)))));
            split(a,out,aBudget);split(z,out,budget-aBudget);
        }
        Box cleanPatch(){
            // Largest actual foreground-free square of source background; use source pixels, not generated dots.
            for(int side:new int[]{64,48,32,24,16,12}){
                if(side>w||side>h)continue;
                for(int y=0;y+side<=h;y+=2)for(int x=0;x+side<=w;x+=2){
                    Box b=new Box(x,y,x+side,y+side);
                    if(count(b)==0)return b;
                }
            }
            return null;
        }
    }

    static float progress(int frame,int count){return frame/(float)Math.max(1,count-1);}
    static float ease(float x){x=Math.max(0,Math.min(1,x));return x*x*(3-2*x);}
    static float scroll(float p){return ease((p-.82f)/.17f);}
    Motion motion(int index,float p){
        Box b=layers.get(index);
        int n=layers.size();
        float interval=.54f/Math.max(1,n);
        float start=.035f+index*interval;
        float duration=Math.min(.15f,Math.max(.065f,interval*1.1f));
        float q=ease((p-start)/duration);
        if(q==0)return new Motion(1,0,0,0,0);
        if(q==1)return new Motion(1,0,0,1,1);
        // A wide short lower strip is revealed progressively; do not wipe through heading glyphs.
        if(b.top>height*.28f&&b.width()>b.height()*5&&b.height()<height*.12f)
            return new Motion(1,0,0,q,q);
        if(index==0||b.top<height*.25f)return new Motion(.86f+.14f*q,0,0,q,1);
        if(b.top>height*.65f)return new Motion(.94f+.06f*q,0,.07f*(1-q),q,1);
        float cx=(b.left+b.right)/(2f*width);
        if(cx<.36f)return new Motion(.94f+.06f*q,-.07f*(1-q),0,q,1);
        if(cx>.64f)return new Motion(.94f+.06f*q,.07f*(1-q),0,q,1);
        return new Motion(.78f+.22f*q,0,0,q,1);
    }
}
