package com.jarvis.ai;

import java.util.ArrayList;
import java.util.List;
import java.util.Collections;

/**
 * Finds safely separable artwork groups on a pale infographic. OCR locates labels for script ordering; it never rewrites or regenerates source text.
 */
final class InfographicLayerPlan {
    static final String STYLE = ArtworkRevealPlan.STYLE;
    static final String LEGACY_SCRIPT_STYLE = "SCRIPT_PANEL_REVEAL_V3";
    static final String PREVIOUS_STYLE = "REGION_REVEAL_V2";
    static boolean isInfographic(String style){return STYLE.equals(style)||PREVIOUS_STYLE.equals(style)||LEGACY_SCRIPT_STYLE.equals(style);}
    private static final int MAX_LAYERS = 14;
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
    static final class Label {
        final Box box; final String text;
        Label(Box box,String text){this.box=box;this.text=text;}
    }
    final int width,height;
    final float[] starts;
    final int scriptMatchedLayers;
    final List<Box> layers;
    final Box blankPatch;
    private InfographicLayerPlan(int w,int h,List<Box> regions,Box blank,String script,List<Label> labels){
        width=w;height=h;blankPatch=blank;
        ScriptRevealOrder.Order sorted=ScriptRevealOrder.order(regions,labels,script,h);
        layers=sorted.boxes;starts=sorted.starts;scriptMatchedLayers=sorted.matched;
    }

    static InfographicLayerPlan analyze(int[] pixels,int w,int h) {
        return analyze(pixels,w,h,"",Collections.emptyList());
    }
    static InfographicLayerPlan analyze(int[] pixels,int w,int h,String script,List<Label> labels) {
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
        Finder f=new Finder(sum,w,h,labels);
        List<Box> boxes=new ArrayList<>();
        Box whole=new Box(0,0,w,h);
        if(f.count(whole)>0)f.split(whole,boxes,MAX_LAYERS);
        // No inferred content means the full artwork gets a single gentle reveal.
        if(boxes.isEmpty())boxes.add(whole);
        return new InfographicLayerPlan(w,h,boxes,f.cleanPatch(),script,labels);
    }

    private static final class Finder{
        final int[] s;final int w,h,stride;final List<Label> labels;
        Finder(int[] s,int w,int h,List<Label> labels){this.s=s;this.w=w;this.h=h;stride=w+1;this.labels=labels;}
        boolean cutsLabel(Box c,int axis,boolean y){
            for(Label label:labels){
                Box b=label.box;
                if(b.left>=c.right||b.right<=c.left||b.top>=c.bottom||b.bottom<=c.top)continue;
                if(y?axis>b.top-1&&axis<b.bottom+1:axis>b.left-1&&axis<b.right+1)return true;
            }
            return false;
        }
        int strip(Box c,int l,int r,boolean y){
            return count(y?new Box(c.left,l,c.right,r):new Box(l,c.top,r,c.bottom));
        }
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
                        if(gap>=8&&mid-lo>=min&&hi-mid>=min&&!cutsLabel(c,mid,alongY)){
                            double balance=1-Math.abs((mid-lo)/(double)(hi-lo)-.5);
                            double value=gap*balance*(alongY?1.28:1.0);
                            if(value>score){score=value;best=mid;horizontal=alongY;}
                        }
                        start=-1;
                    }
                }
            }
            // Infographic panels often share light borders or connecting arrows. A strict
            // zero-ink gutter then misses every icon. Accept a narrow, locally sparse
            // gutter only when it separates two substantial artwork regions and does not
            // cross a recognized text line. Never split a dense illustration arbitrarily.
            if(budget>1)for(boolean y:new boolean[]{true,false}){
                int lo=y?c.top:c.left,hi=y?c.bottom:c.right,span=y?c.width():c.height();
                if(y&&c.height()<h*.25f||!y&&c.height()<h*.29f)continue;
                int margin=y?Math.max(14,h/10):Math.max(25,w/13);
                for(int a=lo+margin;a<hi-margin;a++){
                    if(cutsLabel(c,a,y))continue;
                    int radius=3,window=12;
                    int l=Math.max(lo,a-window),r=Math.min(hi,a+window);
                    int mid=strip(c,a-radius,a+radius,y);
                    int left=strip(c,l,a-radius,y),right=strip(c,a+radius,r,y);
                    double density=mid/(double)(6*span);
                    double neighbors=Math.min(left/(double)((a-radius-l)*span),right/(double)((r-a-radius)*span));
                    if(density>.17||neighbors<.09||density>neighbors*.80)continue;
                    // Do not sever a thick graphic stroke at the split itself.
                    if(strip(c,a,a+1,y)>span*.16)continue;
                    double value=(1-density/Math.max(.01,neighbors))*7;
                    if(!y&&c.top>h*.17f&&c.width()>w*.32f)value+=5;
                    if(y&&a<h*.34f&&c.top<h*.12f)value+=8;
                    if(y&&a>h*.79f&&c.bottom>h*.90f)value+=4;
                    if(value>score){score=value;best=a;horizontal=y;}
                }
            }
            if(best<0||cutsLabel(c,best,horizontal)){out.add(c);return;}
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
        float start=starts[index];
        float interval=index+1<n?starts[index+1]-start:.74f-start;
        float duration=Math.min(.105f,Math.max(.035f,interval*.82f));
        float q=ease((p-start)/duration);
        if(q==0)return new Motion(1,0,0,0,0);
        if(q==1)return new Motion(1,0,0,1,1);
        // A wide short lower strip is revealed progressively; do not wipe through heading glyphs.
        if(b.top>height*.40f&&b.width()>b.height()*7&&b.height()<height*.075f)
            return new Motion(1,0,0,q,q);
        if(index==0||b.top<height*.20f)return new Motion(.86f+.14f*q,0,0,q,1);
        if(b.top>height*.65f)return new Motion(.78f+.22f*q,0,0,q,1);
        float cx=(b.left+b.right)/(2f*width);
        if(cx<.36f)return new Motion(.74f+.26f*q,0,0,q,1);
        if(cx>.64f)return new Motion(.74f+.26f*q,0,0,q,1);
        return new Motion(.78f+.22f*q,0,0,q,1);
    }
}

