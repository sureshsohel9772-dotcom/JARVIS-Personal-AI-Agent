package com.jarvis.ai;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import com.jarvis.ai.InfographicLayerPlan.Box;
import com.jarvis.ai.InfographicLayerPlan.Label;

/**
 * Assigns source artwork to independent, non-overlapping pixel masks.
 * OCR lines are indivisible; visible illustration islands are separate from labels.
 * A flattened image cannot expose occluded objects, so touching artwork stays together.
 */
final class ArtworkRevealPlan {
    static final String STYLE="MASKED_OBJECT_REVEAL_V4";
    static final int MAX_OBJECTS=28;
    final int width,height;
    final int[] owners; // 0 = backdrop, 1...N = reveal layer
    final List<Box> layers;
    final float[] starts;
    final int scriptMatchedLayers;
    final Box blankPatch;
    final int textLayers, iconLayers;

    private ArtworkRevealPlan(int w,int h,int[] o,List<Box> b,int matched, Box patch,int texts,int icons){
        width=w;height=h;owners=o;layers=b;scriptMatchedLayers=matched;blankPatch=patch;
        textLayers=texts;iconLayers=icons;
        starts=new float[b.size()];
        // Never let a poorly matched OCR line consume the entire early timeline.
        // Geometry determines distinct objects; script matches order their parent groups.
        for(int i=0;i<b.size();i++)starts[i]=.025f+i*.76f/Math.max(1,b.size());
    }
    static boolean ink(int c) {
        int r=(c>>16)&255,g=(c>>8)&255,b=c&255;
        int lo=Math.min(r,Math.min(g,b)),hi=Math.max(r,Math.max(g,b));
        return lo<196 || (lo<230&&hi-lo>22);
    }
    private static class Seed {
        final Box box;final boolean text;
        Seed(Box b,boolean t){box=b;text=t;}
    }
    private static Box union(Box a,Box b){return new Box(Math.min(a.left,b.left),Math.min(a.top,b.top),Math.max(a.right,b.right),Math.max(a.bottom,b.bottom));}
    private static boolean contains(Box b,int x,int y){return x>=b.left&&x<b.right&&y>=b.top&&y<b.bottom;}
    private static int distance(Box b,int x,int y){
        int dx=Math.max(0,Math.max(b.left-x,x-b.right+1));
        int dy=Math.max(0,Math.max(b.top-y,y-b.bottom+1));
        return dx*dx+dy*dy;
    }
    private static Box pad(Box b,Box within,int n){
        return new Box(Math.max(within.left,b.left-n),Math.max(within.top,b.top-n),Math.min(within.right,b.right+n),Math.min(within.bottom,b.bottom+n));
    }
    private static boolean near(Box a,Box b,int d){
        return a.left<=b.right+d&&b.left<=a.right+d&&a.top<=b.bottom+d&&b.top<=a.bottom+d;
    }
    static ArtworkRevealPlan analyze(int[] pixels,int w,int h,String script,List<Label> labels){
        InfographicLayerPlan coarse=InfographicLayerPlan.analyze(pixels,w,h,script,labels);
        boolean[] strong=new boolean[w*h], mask=new boolean[w*h];
        for(int i=0;i<pixels.length;i++)strong[i]=ink(pixels[i]);
        // Include neighboring antialiased edges, but no entire rectangle of background.
        for(int y=0;y<h;y++)for(int x=0;x<w;x++)if(strong[y*w+x])
            for(int yy=Math.max(0,y-1);yy<=Math.min(h-1,y+1);yy++)
                for(int xx=Math.max(0,x-1);xx<=Math.min(w-1,x+1);xx++)mask[yy*w+xx]=true;
        int[] owner=new int[w*h];
        ArrayList<Seed> all=new ArrayList<>();
        ArrayList<Box> panels=new ArrayList<>();
        Box header=null;
        for(Box b:coarse.layers){
            if(b.top<h*.12&&b.bottom<=h*.35){
                header=header==null?b:union(header,b);
            }else panels.add(b);
        }
        // Footer legends are not new narrated topics. Reveal them after body objects.
        panels.sort(Comparator.comparing((Box b)->b.top>=h*.84f));
        if(header!=null)panels.add(0,header);
        int texts=0,icons=0;
        for(int p=0;p<panels.size();p++){
            Box b=panels.get(p);
            int budget=Math.max(1,MAX_OBJECTS-all.size()-(panels.size()-p-1));
            List<Seed> seeds;
            if(budget==1)seeds=Arrays.asList(new Seed(b,b==header));
            else if(b==header){
                seeds=seeds(b,strong,w,h,labels,Math.min(4,budget));
                seeds.sort(Comparator.comparing((Seed seed)->!seed.text).thenComparingInt(seed->seed.box.top));
            }else seeds=seeds(b,strong,w,h,labels,budget);
            int begin=all.size();
            all.addAll(seeds);
            for(Seed s:seeds){if(s.text)texts++;else icons++;}
            for(int y=b.top;y<b.bottom;y++)for(int x=b.left;x<b.right;x++){
                int i=y*w+x;if(!mask[i]||owner[i]!=0)continue;
                int best=0,cost=Integer.MAX_VALUE;
                for(int k=0;k<seeds.size();k++){
                    Seed s=seeds.get(k);
                    // OCR label bounds take precedence over an overlapping icon bounding box.
                    int d=distance(s.box,x,y)*4+(s.text?0:1);
                    if(d<cost){best=k;cost=d;}
                }
                owner[i]=begin+best+1;
            }
        }
        if(all.isEmpty())all.add(new Seed(new Box(0,0,w,h),false));
        // Assign edge pixels outside trimmed parent boxes to the closest source object.
        for(int y=0;y<h;y++)for(int x=0;x<w;x++){
            int i=y*w+x;if(!mask[i]||owner[i]!=0)continue;
            int best=0,cost=Integer.MAX_VALUE;
            for(int k=0;k<all.size();k++){
                int d=distance(all.get(k).box,x,y);if(d<cost){best=k;cost=d;}
            }
            owner[i]=best+1;
        }
        // Tighten every layer to its actual mask. Drop empty candidates.
        int n=all.size();
        int[] l=new int[n],t=new int[n],r=new int[n],d=new int[n], remap=new int[n+1];Arrays.fill(l,w);Arrays.fill(t,h);
        for(int y=0;y<h;y++)for(int x=0;x<w;x++){
            int k=owner[y*w+x]-1;if(k<0)continue;
            l[k]=Math.min(l[k],x);t[k]=Math.min(t[k],y);r[k]=Math.max(r[k],x+1);d[k]=Math.max(d[k],y+1);
        }
        ArrayList<Box> layers=new ArrayList<>();texts=0;icons=0;
        for(int k=0;k<n;k++)if(r[k]>l[k]&&d[k]>t[k]){
            layers.add(new Box(l[k],t[k],r[k],d[k]));remap[k+1]=layers.size();
            if(all.get(k).text)texts++;else icons++;
        }
        for(int i=0;i<owner.length;i++)owner[i]=remap[owner[i]];
        return new ArtworkRevealPlan(w,h,owner,layers,coarse.scriptMatchedLayers,coarse.blankPatch,texts,icons);
    }

    private static List<Seed> seeds(Box panel,boolean[] ink,int w,int h,List<Label> labels,int budget){
        ArrayList<Seed> result=new ArrayList<>();
        for(Label label:labels){
            Box a=label.box;int cx=(a.left+a.right)/2,cy=(a.top+a.bottom)/2;
            if(!contains(panel,cx,cy))continue;
            Box b=pad(a,panel,Math.max(2,h/100));
            if(b.width()<=0||b.height()<=0)continue;
            // Combine adjacent lines of the same sentence or label; do not pop individual letters.
            boolean merged=false;
            for(int k=0;k<result.size();k++){
                Box c=result.get(k).box;
                int overlap=Math.min(b.right,c.right)-Math.max(b.left,c.left);
                if(overlap>Math.min(b.width(),c.width())/2&&near(b,c,2)){
                    result.set(k,new Seed(union(b,c),true));merged=true;break;
                }
            }
            if(!merged)result.add(new Seed(b,true));
        }
        // Find dense illustration cores rather than thin panel frames or dotted paper.
        boolean[] core=new boolean[w*h],visited=new boolean[w*h];
        int radius=Math.max(1,h/100);
        for(int y=panel.top;y<panel.bottom;y++)for(int x=panel.left;x<panel.right;x++){
            if(!ink[y*w+x])continue;
            boolean text=false;for(Seed s:result)if(contains(s.box,x,y)){text=true;break;}
            if(text)continue;
            int count=0,total=0;
            for(int yy=Math.max(panel.top,y-radius);yy<=Math.min(panel.bottom-1,y+radius);yy++)
              for(int xx=Math.max(panel.left,x-radius);xx<=Math.min(panel.right-1,x+radius);xx++){total++;if(ink[yy*w+xx])count++;}
            if(count*3>=total*2)core[y*w+x]=true;
        }
        // Bridge tiny gaps inside an icon. A narrow border is not a dense seed.
        boolean[] bridge=core.clone();
        int join=Math.max(2,h/100);
        for(int y=panel.top;y<panel.bottom;y++)for(int x=panel.left;x<panel.right;x++)if(core[y*w+x])
            for(int yy=Math.max(panel.top,y-join);yy<=Math.min(panel.bottom-1,y+join);yy++)
                for(int xx=Math.max(panel.left,x-join);xx<=Math.min(panel.right-1,x+join);xx++)bridge[yy*w+xx]=true;
        int[] q=new int[w*h];
        ArrayList<Box> icons=new ArrayList<>();
        for(int y=panel.top;y<panel.bottom;y++)for(int x=panel.left;x<panel.right;x++){
            int at=y*w+x;if(!bridge[at]||visited[at])continue;
            int first=0,last=0,minX=x,maxX=x,minY=y,maxY=y,points=0;
            q[last++]=at;visited[at]=true;
            while(first<last){
                int z=q[first++],xx=z%w,yy=z/w;
                minX=Math.min(minX,xx);maxX=Math.max(maxX,xx);minY=Math.min(minY,yy);maxY=Math.max(maxY,yy);
                if(core[z])points++;
                for(int direction=0;direction<4;direction++){
                    int nx=xx+(direction==0?-1:direction==1?1:0),ny=yy+(direction==2?-1:direction==3?1:0);
                    if(!contains(panel,nx,ny))continue;
                    int ni=ny*w+nx;if(bridge[ni]&&!visited[ni]){visited[ni]=true;q[last++]=ni;}
                }
            }
            if(points>=Math.max(12,h*h/1800)&&(maxX-minX>=h/32&&maxY-minY>=h/32))
                icons.add(new Box(minX,minY,maxX+1,maxY+1));
        }
        icons.sort(Comparator.comparingInt((Box b)->-b.width()*b.height()));
        if(!icons.isEmpty()){
            int largest=icons.get(0).width()*icons.get(0).height();
            icons.removeIf(b->b.width()*b.height()<Math.max(60,largest*.10f));
        }
        // Avoid a label-only plan: assign its remaining icon the unmet central region.
        if(icons.isEmpty()&&result.size()>0){
            int top=panel.top,bottom=panel.bottom;
            for(Seed s:result){
                if(s.box.top<=panel.top+panel.height()/3)top=Math.max(top,s.box.bottom);
                if(s.box.bottom>=panel.bottom-panel.height()/3)bottom=Math.min(bottom,s.box.top);
            }
            if(bottom-top>h/13)icons.add(new Box(panel.left,top,panel.right,bottom));
        }
        for(Box icon:icons){
            if(result.size()>=budget)break;
            result.add(new Seed(icon,false));
        }
        if(result.isEmpty()||result.size()>budget)return Arrays.asList(new Seed(panel,false));
        result.sort(Comparator.comparingInt((Seed s)->(s.box.top+s.box.bottom)/2).thenComparingInt(s->s.box.left));
        return result;
    }
    InfographicLayerPlan.Motion motion(int i,float p){
        float start=starts[i],interval=.76f/Math.max(1,layers.size());
        float duration=Math.min(.11f,Math.max(.029f,interval*.92f));
        float q=InfographicLayerPlan.ease((p-start)/duration);
        return new InfographicLayerPlan.Motion(.79f+.21f*q,0,0,q,1);
    }
}
