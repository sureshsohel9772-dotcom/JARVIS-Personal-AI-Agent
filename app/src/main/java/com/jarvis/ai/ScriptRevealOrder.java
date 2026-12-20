package com.jarvis.ai;

import java.text.Normalizer;
import java.util.*;
import java.util.regex.*;
import com.jarvis.ai.InfographicLayerPlan.Box;
import com.jarvis.ai.InfographicLayerPlan.Label;

/** OCR is read-only. The words merely choose when original artwork appears. */
final class ScriptRevealOrder {
    private static final Pattern WORD=Pattern.compile("[\\p{L}\\p{M}\\p{N}]+");
    private static final Set<String> COMMON=new HashSet<>(Arrays.asList(
        "का","की","के","में","से","को","है","हैं","और","भी","तो","कि","यह","इस","वो","पर","कर","हो","आप","एक","मैं","कितना","कितनी","कितने","बिजनेस","business","the","and","of","to"));
    static final class Order {
        final List<Box> boxes;final float[] starts;final int matched;
        Order(List<Box> b,float[] s,int m){boxes=b;starts=s;matched=m;}
    }
    static List<String> words(String text){
        ArrayList<String> out=new ArrayList<>();
        String s=Normalizer.normalize(text==null?"":text,Normalizer.Form.NFKC).toLowerCase(Locale.ROOT);
        Matcher m=WORD.matcher(s);
        while(m.find()){
            StringBuilder b=new StringBuilder();
            for(char c:m.group().toCharArray())b.append(c>='०'&&c<='९'?(char)('0'+c-'०'):c);
            out.add(b.toString());
        }
        return out;
    }
    private static double weight(String word){
        if(COMMON.contains(word))return 0;
        if(word.matches("[0-9]+"))return 3;
        return word.length()>=3?Math.min(3,word.length()*.45):0;
    }
    private static boolean matches(String a,String b){
        if(a.equals(b))return true;
        // Hindi inflections: कमाई/कमाता, बेचकर/बेचने, रुपये/रुपया.
        if(a.matches("[0-9]+")||b.matches("[0-9]+"))return false;
        return a.length()>=5&&b.length()>=5&&a.substring(0,4).equals(b.substring(0,4));
    }
    static double anchor(List<String> script,List<String> labels){
        if(script.isEmpty())return Double.NaN;
        double best=0,pos=0;
        // A nearby cluster of matching terms is stronger than one repeated generic label.
        for(int i=0;i<script.size();i++){
            double score=0,weighted=0;
            Set<String> used=new HashSet<>();
            for(int j=i;j<Math.min(i+6,script.size());j++){
                String word=script.get(j);
                double w=weight(word);if(w==0||used.contains(word))continue;
                for(String label:labels)if(matches(word,label)){
                    used.add(word);score+=w;weighted+=w*j;break;
                }
            }
            if(score>best){best=score;pos=weighted/score;}
        }
        return best>=1.35?pos/Math.max(1,script.size()-1):Double.NaN;
    }
    private static class Item {
        Box box;double anchor;boolean headline;int index;
        Item(Box b,double a,boolean h,int i){box=b;anchor=a;headline=h;index=i;}
    }
    static Order order(List<Box> boxes,List<Label> labels,String text,int height){
        List<String> script=words(text);
        List<Item> items=new ArrayList<>();
        int matched=0;
        for(int i=0;i<boxes.size();i++){
            Box b=boxes.get(i);List<String> labelWords=new ArrayList<>();
            for(Label label:labels){
                Box l=label.box;int x=(l.left+l.right)/2,y=(l.top+l.bottom)/2;
                if(x>=b.left&&x<b.right&&y>=b.top&&y<b.bottom)labelWords.addAll(words(label.text));
            }
            boolean headline=b.bottom<=height*.32&&b.top<height*.18;
            double a=anchor(script,labelWords);
            if(!headline&&!Double.isNaN(a))matched++;
            items.add(new Item(b,a,headline,i));
        }
        // Attach unlabeled, adjacent icon crops to the nearest labelled group for timing.
        for(Item i:items)if(!i.headline&&Double.isNaN(i.anchor)){
            Item near=null;double dist=Double.MAX_VALUE;
            for(Item j:items)if(!j.headline&&!Double.isNaN(j.anchor)){
                double dx=(i.box.left+i.box.right-j.box.left-j.box.right)/2.0;
                double dy=(i.box.top+i.box.bottom-j.box.top-j.box.bottom)/2.0;
                int overlap=Math.min(i.box.right,j.box.right)-Math.max(i.box.left,j.box.left);
                double d=dx*dx+dy*dy;
                if(overlap>=Math.min(i.box.width(),j.box.width())*.65&&Math.abs(dy)<height*.48)d*=.25;
                if(d<dist){near=j;dist=d;}
            }
            if(near!=null&&dist<height*height*.10)i.anchor=near.anchor;
        }
        int size=items.size();
        for(Item i:items)if(Double.isNaN(i.anchor))i.anchor=i.index/(double)Math.max(1,size-1);
        // Keep header first; script matches reorder the body, not the source pixels.
        items.sort(Comparator.comparing((Item i)->!i.headline).thenComparingDouble(i->i.anchor).thenComparingInt(i->i.index));
        List<Box> result=new ArrayList<>();float[] starts=new float[size];
        float prev=.005f;
        for(int k=0;k<size;k++){
            Item i=items.get(k);result.add(i.box);
            float low=k==0?.025f:prev+.025f,high=.66f-(size-1-k)*.025f;
            float desired=i.headline?.025f+k*.055f:.10f+(float)i.anchor*.54f;
            if(matched==0)desired=.025f+k*.61f/Math.max(1,size);
            starts[k]=Math.max(low,Math.min(high,desired));prev=starts[k];
        }
        return new Order(result,starts,matched);
    }
}
