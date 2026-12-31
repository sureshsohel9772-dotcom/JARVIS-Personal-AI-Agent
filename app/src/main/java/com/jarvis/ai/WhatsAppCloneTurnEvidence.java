package com.jarvis.ai;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Read-only turn recognition. No raw text or screenshots are persisted. */
final class WhatsAppCloneTurnEvidence {
    interface Pixels { int color(int x, int y); }
    static final class Box {
        final int left, top, right, bottom;
        Box(int l,int t,int r,int b){left=l;top=t;right=r;bottom=b;}
        int width(){return right-left;}
        int height(){return bottom-top;}
        int cx(){return (left+right)/2;}
        int cy(){return (top+bottom)/2;}
        boolean containsCenter(Box b){return b!=null && b.cx()>=left && b.cx()<right
            && b.cy()>=top && b.cy()<bottom;}
        boolean containsTextAnchor(Box b){
            if(containsCenter(b))return true;
            if(b==null||b.width()<=0||b.height()<=0||b.cx()<left||b.cx()>=right)return false;
            int x=Math.min(right,b.right)-Math.max(left,b.left),y=Math.min(bottom,b.bottom)-Math.max(top,b.top);
            return x>=Math.min(width(),b.width())*.65&&y>=Math.min(height(),b.height())*.65;
        }
    }
    private WhatsAppCloneTurnEvidence(){}
    static String normalized(String text){
        if(text==null)return "";
        return text.toLowerCase(Locale.ROOT).replaceAll("[\\p{Cf}]", "")
            .replaceAll("[^\\p{L}\\p{M}\\p{N}]+"," ").trim().replaceAll("\\s+"," ");
    }
    static boolean readMore(String text){
        String s=normalized(text);
        return s.equals("read more") || s.equals("और पढ़ें") || s.equals("और पढ़ें");
    }
    // The displayed prefix must be exact (ignoring layout/punctuation only), sufficiently
    // long and uniquely identify this scene among ALL verified saved scene prompts.
    // A separate Read more accessibility node is accepted only inside the same visual bubble.
    static boolean matches(String expected,String visible,boolean separateReadMore,List<String> allPrompts){
        String p=normalized(expected),v=normalized(visible);
        if(p.isEmpty()||v.isEmpty()||allPrompts==null||allPrompts.isEmpty())return false;
        if(v.equals(p))return uniquePrefix(p,p,allPrompts);
        String raw=visible==null?"":visible;
        String low=raw.toLowerCase(Locale.ROOT);
        int mark=low.lastIndexOf("read more");
        if(mark<0)mark=low.lastIndexOf("और पढ़ें");
        if(mark<0)mark=low.lastIndexOf("और पढ़ें");
        if(mark>=0)raw=raw.substring(0,mark);
        else if(!separateReadMore)return false;
        String prefix=normalized(raw);
        // A collapsed bubble can end mid-word (for example 'dis...').
        // Exact normalized prefix must include at least 180 characters and 24 words.
        return prefix.length()>=180 && prefix.split(" ").length>=24
            && p.startsWith(prefix) && uniquePrefix(p,prefix,allPrompts);
    }
    private static boolean uniquePrefix(String expected,String prefix,List<String> prompts){
        int count=0;
        for(String value:prompts){
            String n=normalized(value);
            if(n.startsWith(prefix)){
                if(!n.equals(expected))return false;
                if(++count>1)return false;
            }
        }
        return count==1;
    }
    // Incoming or neutral chat backgrounds are not valid outgoing evidence.
    private static boolean outgoingGreen(int c){
        int r=(c>>16)&255,g=(c>>8)&255,b=c&255;
        return (r>=145 && g>=175 && g-r>=19 && g-b>=20)
            || (r<=82 && g>=45 && g<=160 && g-r>=24 && g-b>=8);
    }
    static List<Box> outgoingBubbles(Pixels p,int w,int h,int top,int bottom){
        List<Box> out=new ArrayList<>();
        if(p==null||w<240||bottom<=top)return out;
        int step=Math.max(1,w/360),start=Math.max(0,top),end=Math.min(h,bottom);
        int first=-1,last=-1,l=w,r=0;
        for(int y=start;y<end;y+=step){
            int count=0,min=w,max=0;
            for(int x=w/10;x<w*98/100;x+=step)if(outgoingGreen(p.color(x,y))){
                count++;min=Math.min(min,x);max=Math.max(max,x);
            }
            boolean row=count*step>=w*.32 && max>=w*.89 && max-min>=w*.43;
            if(row){
                if(first<0||y-last>w*.035){
                    if(first>=0 && last-first>=w*.055)out.add(new Box(l,first,Math.min(w,r+step),Math.min(end,last+step)));
                    first=y;l=w;r=0;
                }
                last=y;l=Math.min(l,min);r=Math.max(r,max);
            }
        }
        if(first>=0 && last-first>=w*.055)out.add(new Box(l,first,Math.min(w,r+step),Math.min(end,last+step)));
        return out;
    }

    /** Locate the SAME previously verified outgoing bubble, without re-running expensive OCR. */
    static Box sameAnchor(Box original,List<Box> current,int width){
        if(original==null||current==null)return null;
        int tol=Math.max(4,width/90);
        Box match=null;
        for(Box b:current){
            if(b==null||Math.abs(original.left-b.left)>tol||Math.abs(original.right-b.right)>tol
                ||Math.abs(original.top-b.top)>tol||Math.abs(original.bottom-b.bottom)>tol)continue;
            if(match!=null)return null;
            match=b;
        }
        return match;
    }
    static boolean blueInk(int c){
        int r=(c>>16)&255,g=(c>>8)&255,b=c&255;
        return r<220 && b>r+18 && b>=g-4 && b>60;
    }
    // Find exactly one broad band of navy/cyan illustration ink after the outgoing bubble.
    // Text and timestamps alone do not satisfy these size and span guards.
    static Box artworkInkBand(Pixels p,int w,int h,int minY,int maxY){
        if(p==null||w<240||maxY-minY<w*.25)return null;
        int step=Math.max(1,w/360),first=-1,last=-1,left=w,right=0,count=0,groups=0;
        for(int y=Math.max(0,minY);y<Math.min(h,maxY);y+=step){
            int row=0,rl=w,rr=0;
            for(int x=w*4/100;x<w*96/100;x+=step)if(blueInk(p.color(x,y))){
                row++;rl=Math.min(rl,x);rr=Math.max(rr,x);
            }
            if(row<4)continue;
            if(first<0||y-last>w*.045){
                if(first>=0&&last-first>=w*.055)groups++;
                first=y;count=0;left=w;right=0;
            }
            last=y;count+=row;left=Math.min(left,rl);right=Math.max(right,rr);
        }
        if(first<0||last-first<w*.065||last-first>w*.52||groups!=0||count<75||right-left<w*.07)return null;
        return new Box(left,first,Math.min(w,right+step),Math.min(h,last+step));
    }
    /** Bright landscape artwork inset inside a dark fullscreen viewer, never the toolbar. */
    static Box viewerArtworkFrame(Pixels p,int w,int h){
        if(p==null||w<240||h<w*1.3)return null;
        int step=Math.max(1,w/360),first=-1,last=-1,bestT=-1,bestB=-1;
        for(int y=h/5;y<h*4/5;y+=step){
            int bright=0;
            for(int x:new int[]{w/10,w/5,w*4/5,w*9/10})
                if(light(p.color(x,y)))bright++;
            if(bright>=3){
                if(first<0||y-last>w*.025){if(first>=0&&last-first>bestB-bestT){bestT=first;bestB=last;}first=y;}
                last=y;
            }
        }
        if(first>=0&&last-first>bestB-bestT){bestT=first;bestB=last;}
        if(bestT<0||bestB-bestT<w*.31)return null;
        int l=-1,r=-1;
        for(int x=0;x<w;x+=step){
            int bright=0;
            for(int i=1;i<=7;i++)if(light(p.color(x,bestT+(bestB-bestT)*i/8)))bright++;
            if(bright>=5){if(l<0)l=x;r=x;}
        }
        if(l<0||r-l<w*.65)return null;
        Box box=new Box(l,bestT,Math.min(w,r+step),Math.min(h,bestB+step));
        if(box.width()/(double)box.height()<1.55||box.width()/(double)box.height()>2.02)return null;
        // A white chat background is not a viewer.
        int dark=0;
        for(int x:new int[]{w/10,w/2,w*9/10})
            for(int y:new int[]{Math.max(h/6,bestT-w/10),Math.min(h*5/6,bestB+w/10)})
                if(!light(p.color(x,y)))dark++;
        return dark>=5?box:null;
    }
    private static boolean light(int c){return ((c>>16)&255)+((c>>8)&255)+(c&255)>390;}
    static List<Box> landscapeCrops(Box ink,int w,int h,int minY,int maxY){
        List<Box> boxes=new ArrayList<>();
        if(ink==null)return boxes;
        for(double x:new double[]{.035,.045,.055,.065,.075})
            for(double width:new double[]{.76,.79,.82,.85,.88,.90,.92}){
                int l=(int)Math.round(w*x),rw=(int)Math.round(w*width),rh=(int)Math.round(rw*9.0/16);
                if(l+rw>w||l>ink.left||l+rw<ink.right)continue;
                for(double offset:new double[]{-.09,-.055,-.025,0,.025,.055,.09}){
                    int t=(int)Math.round(ink.cy()-rh/2.0+w*offset),b=t+rh;
                    if(t<minY||b>maxY||t>ink.top||b<ink.bottom||t<0||b>h)continue;
                    boxes.add(new Box(l,t,l+rw,b));
                }
            }
        return boxes;
    }
}
