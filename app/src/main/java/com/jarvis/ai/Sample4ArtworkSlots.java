package com.jarvis.ai;

import java.util.*;

/** One shared, deterministic slot layout for all topics. No generated text is used as labels. */
final class Sample4ArtworkSlots {
    static final int MAX_SLOTS=8;
    static int columns(int n){return n<=5?n:4;}
    static int rows(int n){return (n+columns(n)-1)/columns(n);}
    /** Split unknown subjects at natural clauses, keeping every visible phrase contiguous
     * in the source, and cap the page density by joining adjacent clauses. */
    static List<String> adaptivePhrases(String script){
        List<String> phrases=new ArrayList<>();
        List<int[]> ranges=new ArrayList<>();
        java.util.regex.Matcher m=java.util.regex.Pattern.compile("[^,;।!?…—]+[,;।!?…—]*").matcher(script);
        while(m.find()){
            int a=m.start(),b=m.end();
            while(a<b&&Character.isWhitespace(script.charAt(a)))a++;
            while(b>a&&Character.isWhitespace(script.charAt(b-1)))b--;
            if(a<b)ranges.add(new int[]{a,b});
        }
        if(ranges.size()<=1)return Sample4PagePlan.groups(script);
        while(ranges.size()>4){
            int best=0;
            for(int i=1;i<ranges.size()-1;i++)
                if(ranges.get(i+1)[1]-ranges.get(i)[0]<ranges.get(best+1)[1]-ranges.get(best)[0])best=i;
            ranges.get(best)[1]=ranges.remove(best+1)[1];
        }
        for(int[] r:ranges)phrases.add(script.substring(r[0],r[1]));
        return phrases;
    }
    static Sample4MotionPlan.Page preview(String script){
        return Sample4MotionPlan.create(new LocalFinalEditPlan.Scene(1,0,12000,8000),script);
    }
    static boolean needsArtwork(Sample4MotionPlan.Page page){
        return !page.beats.isEmpty();
    }
    static String instruction(String script){
        Sample4MotionPlan.Page p=preview(script);
        int n=p.beats.size();
        if(Sample4PagePlan.textOnly(script))return "Very short introduction: use one minimal text-free line-art motif, centered on white. JARVIS draws the native title. ";
        if(n<1||n>MAX_SLOTS)return "Use separated text-free relevant line-art illustrations in the order of the scene script. No visible text. ";
        StringBuilder out=new StringBuilder("Make exactly ").append(n).append(" independent illustration cells in a ")
            .append(columns(n)).append("-column by ").append(rows(n)).append("-row equal grid, row-major, starting at top left. ")
            .append("One self-contained composition per meaning below; maintain this exact cell count and left-to-right, top-to-bottom order even when adjacent meanings are closely related. Never combine multiple cells into one continuous scene or add extra cells. ")
            .append("Keep every relevant original object in its own cell with generous white margins: at least 10 percent of the cell width on both left and right and 10 percent of the cell height on both top and bottom. Leave every gutter fully pure white edge to edge; no shared props, cables, walls, floor lines, shadows or outlines may cross any gutter. Keep visual scale and the baseline balanced within each row, with complete uncropped objects. Never omit illustrations needed by the script. Do not draw grid lines, arrows between cells, decorations, letters, digits, or captions. ")
            .append("Render detailed, recognizable professional editorial illustrations of the specific object or action for each exact phrase, not generic pictograms, emoji or stick figures. Use coherent perspective, visible mechanical details and soft cyan fills. Vary viewpoint and composition when a topic repeats. For a process, illustrate the action (e.g., a technician checking equipment), not merely the noun. Never print the phrases. Empty unused last-row cells stay white. ");
        for(int i=0;i<n;i++)out.append("Cell ").append(i+1).append(" meaning: ").append(p.beats.get(i).label).append("; ");
        // The downstream animator must independently reveal each spoken concept.
        // The approved V15 renderer and its timing are unchanged.
        return out.append("In the final Meta AI image-generation prompt explicitly preserve the cell count, each cell's subject in order, and the uninterrupted white gutters. Require one separate whole illustration per cell so the corresponding native Hindi label can appear directly underneath. ").toString();
    }
    static final class Bounds {
        final int l,t,r,b;
        Bounds(int a,int c,int d,int e){l=a;t=c;r=d;b=e;}
        int width(){return r-l;}int height(){return b-t;}
    }
    static boolean ink(int pixel){
        int a=pixel>>>24,r=(pixel>>>16)&255,g=(pixel>>>8)&255,b=pixel&255;
        int min=Math.min(r,Math.min(g,b)),max=Math.max(r,Math.max(g,b));
        return a>40&&(min<224||max-min>23);
    }
    static boolean whiteEnough(int pixel){
        int a=pixel>>>24,r=(pixel>>>16)&255,g=(pixel>>>8)&255,b=pixel&255;
        return a<40||(Math.min(r,Math.min(g,b))>=235&&Math.max(r,Math.max(g,b))-Math.min(r,Math.min(g,b))<=17);
    }
    /** Reject merged/cropped/solid-background artwork, rather than assigning the wrong cell. */
    static List<Bounds> inspect(int[] pixels,int w,int h,int n){
        if(n<1||n>MAX_SLOTS||w<64||h<64||pixels.length!=(long)w*h)return Collections.emptyList();
        int cols=columns(n),rows=rows(n);
        List<Bounds> result=new ArrayList<>();
        for(int index=0;index<cols*rows;index++){
            int col=index%cols,row=index/cols,l=col*w/cols,r=(col+1)*w/cols,t=row*h/rows,b=(row+1)*h/rows;
            int padX=Math.max(2,(r-l)/14),padY=Math.max(2,(b-t)/14);
            int minX=r,minY=b,maxX=l-1,maxY=t-1,ink=0,edgeInk=0,edgeCount=0,dark=0;
            for(int y=t;y<b;y++)for(int x=l;x<r;x++){
                int pixel=pixels[y*w+x];
                boolean edge=x<l+padX||x>=r-padX||y<t+padY||y>=b-padY;
                if(edge){edgeCount++;if(!whiteEnough(pixel))edgeInk++;}
                if(!ink(pixel))continue;
                ink++;minX=Math.min(minX,x);maxX=Math.max(maxX,x);minY=Math.min(minY,y);maxY=Math.max(maxY,y);
                if(Math.min((pixel>>>16)&255,Math.min((pixel>>>8)&255,pixel&255))<150)dark++;
            }
            int area=(r-l)*(b-t);
            if(index>=n){if(ink>area/100)return Collections.emptyList();continue;}
            if(edgeInk>Math.max(2,edgeCount/100)||ink<Math.max(12,area/350)||ink>area*.58||dark<Math.max(8,area/2500)
                ||maxX-minX<(r-l)/12||maxY-minY<(b-t)/12)return Collections.emptyList();
            if(minX<l+padX/2||maxX>=r-padX/2||minY<t+padY/2||maxY>=b-padY/2)return Collections.emptyList();
            int margin=Math.max(2,Math.min(r-l,b-t)/50);
            result.add(new Bounds(Math.max(l,minX-margin),Math.max(t,minY-margin),Math.min(r,maxX+1+margin),Math.min(b,maxY+1+margin)));
        }
        return result;
    }
    /** Source-first groups: cuts are permitted only across fully white gaps. */
    static final class Part {
        final Bounds bounds; final int beat; final boolean supplement;
        Part(Bounds b,int i,boolean s){bounds=b;beat=i;supplement=s;}
    }
    static final class SourceLayout {
        final Bounds canvas; final List<Part> parts;
        SourceLayout(Bounds b,List<Part> p){canvas=b;parts=Collections.unmodifiableList(new ArrayList<>(p));}
        boolean valid(){return canvas!=null&&!parts.isEmpty();}
    }
    private static Bounds trim(int[] a,int w,Bounds b){
        int l=b.r,t=b.b,r=b.l,d=b.t;
        for(int y=b.t;y<b.b;y++)for(int x=b.l;x<b.r;x++){
            if(whiteEnough(a[y*w+x]))continue;
            l=Math.min(l,x);t=Math.min(t,y);r=Math.max(r,x+1);d=Math.max(d,y+1);
        }
        return r<=l||d<=t?null:new Bounds(l,t,r,d);
    }
    private static boolean meaningful(int[] a,int w,Bounds b){
        int n=0;
        for(int y=b.t;y<b.b;y++)for(int x=b.l;x<b.r;x++){
            int p=a[y*w+x];
            if(ink(p)&&Math.min((p>>>16)&255,Math.min((p>>>8)&255,p&255))<160&&++n>=8)return true;
        }
        return false;
    }
    private static final class Cut {
        final boolean vertical;final int at;final float score;
        Cut(boolean v,int a,float s){vertical=v;at=a;score=s;}
    }
    private static Cut bestCut(int[] a,int w,Bounds b){
        int[] cols=new int[b.width()],rows=new int[b.height()];
        for(int y=b.t;y<b.b;y++)for(int x=b.l;x<b.r;x++)if(!whiteEnough(a[y*w+x])){
            cols[x-b.l]++;rows[y-b.t]++;
        }
        Cut best=null;
        for(int axis=0;axis<2;axis++){
            int[] hist=axis==0?cols:rows;
            int gap=Math.max(4,Math.round(hist.length*.008f)),side=Math.max(6,Math.round(hist.length*.035f));
            for(int i=0;i<hist.length;){
                if(hist[i]!=0){i++;continue;}
                int start=i;while(i<hist.length&&hist[i]==0)i++;
                int len=i-start;if(len<gap||start<side||hist.length-i<side)continue;
                float score=(len/(float)hist.length)*(axis==0?1.3f:1f);
                if(best==null||score>best.score)best=new Cut(axis==0,(axis==0?b.l:b.t)+(i+start)/2,score);
            }
        }
        return best;
    }
    private static List<Bounds> splitGroups(int[] a,int w,Bounds root,int limit){
        List<Bounds> groups=new ArrayList<>();groups.add(root);
        while(groups.size()<limit){
            int best=-1;Cut cut=null;
            for(int i=0;i<groups.size();i++){
                Cut c=bestCut(a,w,groups.get(i));
                if(c!=null&&(cut==null||c.score>cut.score)){best=i;cut=c;}
            }
            if(cut==null)break;
            Bounds b=groups.get(best);
            Bounds first=trim(a,w,cut.vertical?new Bounds(b.l,b.t,cut.at,b.b):new Bounds(b.l,b.t,b.r,cut.at));
            Bounds second=trim(a,w,cut.vertical?new Bounds(cut.at,b.t,b.r,b.b):new Bounds(b.l,cut.at,b.r,b.b));
            if(first==null||second==null||!meaningful(a,w,first)||!meaningful(a,w,second))break;
            groups.set(best,first);groups.add(best+1,second);
        }
        return groups;
    }
    /** Only genuinely independent grid cells with at least two source anchors
     * can license supplementary icons; irregular pictures are never replaced. */
    private static SourceLayout aligned(int[] a,int w,int h,int n,Bounds root){
        if(n<2||n>MAX_SLOTS)return null;
        int cols=columns(n),rows=rows(n),anchors=0,missing=0;
        List<Part> out=new ArrayList<>();
        for(int i=0;i<cols*rows;i++){
            Bounds cell=new Bounds(i%cols*w/cols,i/cols*h/rows,(i%cols+1)*w/cols,(i/cols+1)*h/rows);
            Bounds b=trim(a,w,cell);
            if(b==null){if(i<n){missing++;out.add(new Part(cell,i,true));}continue;}
            int px=Math.max(2,cell.width()/14),py=Math.max(2,cell.height()/14);
            if(i>=n||!meaningful(a,w,b)||b.l<cell.l+px||b.r>cell.r-px||b.t<cell.t+py||b.b>cell.b-py)return null;
            anchors++;
            for(Bounds group:splitGroups(a,w,b,4))out.add(new Part(group,i,false));
        }
        return anchors>=2&&missing<=anchors?new SourceLayout(missing==0?root:new Bounds(0,0,w,h),out):null;
    }
    static SourceLayout sourceLayout(int[] a,int w,int h,int beats){
        if(w<64||h<64||beats<1||a.length!=(long)w*h)return new SourceLayout(null,Collections.emptyList());
        Bounds root=trim(a,w,new Bounds(0,0,w,h));
        if(root==null||!meaningful(a,w,root))return new SourceLayout(null,Collections.emptyList());
        SourceLayout exact=aligned(a,w,h,beats,root);
        if(exact!=null)return exact;
        List<Bounds> groups=splitGroups(a,w,root,Math.max(4,Math.min(16,beats*3)));
        List<Part> parts=new ArrayList<>();
        // A wide one-row montage has spatially arranged concepts; assign its pieces
        // to the corresponding horizontal speech slot. Constrain the assignment to
        // preserve order and, when possible, give every beat original artwork.
        boolean horizontal=root.width()>=root.height()*1.45f;
        int previous=0,m=groups.size();
        for(int i=0;i<m;i++){
            Bounds b=groups.get(i);
            int beat;
            if(m==1)beat=0;
            else if(m==beats)beat=i;
            else if(m<beats)beat=Math.round(i*(beats-1f)/(m-1));
            else {
                int ideal=horizontal?(int)(((b.l+b.r)/2f-root.l)*beats/root.width()+.08f):i*beats/m;
                int lower=Math.max(previous,beats-(m-i));
                int upper=i==0?0:Math.min(beats-1,previous+1);
                beat=Math.max(lower,Math.min(upper,ideal));
            }
            previous=beat;
            parts.add(new Part(b,beat,false));
        }
        return new SourceLayout(root,parts);
    }
    /** All source pixels outside the white background must be retained once. */
    static boolean coversSource(int[] pixels,int w,int h,SourceLayout layout){
        if(!layout.valid())return false;
        long total=0,kept=0;
        for(int pixel:pixels)if(!whiteEnough(pixel))total++;
        for(int i=0;i<layout.parts.size();i++){
            Part p=layout.parts.get(i);if(p.supplement)continue;
            Bounds b=p.bounds;
            if(b.l<0||b.t<0||b.r>w||b.b>h)return false;
            for(int j=0;j<i;j++){
                Part q=layout.parts.get(j);if(q.supplement)continue;
                Bounds a=q.bounds;if(b.l<a.r&&a.l<b.r&&b.t<a.b&&a.t<b.b)return false;
            }
            for(int y=b.t;y<b.b;y++)for(int x=b.l;x<b.r;x++)if(!whiteEnough(pixels[y*w+x]))kept++;
        }
        return total>0&&total==kept;
    }
    private Sample4ArtworkSlots(){}
}

