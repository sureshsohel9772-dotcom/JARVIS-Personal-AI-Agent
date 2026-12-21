package com.jarvis.ai;

import android.graphics.*;
import java.util.*;

/** Authored vector illustrations. Each component gets its own trace, then its own colour fill. */
final class Sample4NativeSketch {
    private static final int NAVY=0xff264767,CYAN=0xff08aacb,PALE=0xffe3f3f8,WHITE=0xfff8fcfe,
        BLUE=0xff91d2e5,MID=0xff55b4d3,GREEN=0xffc6dfb5,GREEN_DARK=0xff8eb8a3,
        GOLD=0xffffd784,RED=0xffe7a09a,GRID=0xffc7dfea;
    private static final float VW=132,VH=100;
    private static final class Shape {
        final Path path; final int fill,stroke; final float width;
        final PathMeasure measure; final float length;
        Shape(Path p,int f,int s,float w){
            path=p;fill=f;stroke=s;width=w;measure=new PathMeasure(p,false);length=measure.getLength();
        }
    }
    private final List<List<Shape>> parts=new ArrayList<>();
    private List<Shape> shapes;
    private RectF artworkBounds;
    private final List<RectF> partBounds=new ArrayList<>();
    private Sample4NativeSketch(){part();}
    private void part(){shapes=new ArrayList<>();parts.add(shapes);}
    private void shape(Path p,int fill,int stroke,float width){shapes.add(new Shape(p,fill,stroke,width));}
    private void poly(int fill,float...xy){
        Path p=new Path();p.moveTo(xy[0],xy[1]);for(int i=2;i<xy.length;i+=2)p.lineTo(xy[i],xy[i+1]);p.close();shape(p,fill,NAVY,1.25f);
    }
    private void line(int color,float...xy){
        Path p=new Path();p.moveTo(xy[0],xy[1]);for(int i=2;i<xy.length;i+=2)p.lineTo(xy[i],xy[i+1]);shape(p,0,color,1.5f);
    }
    private void rect(float x,float y,float r,float b,float radius,int fill){
        Path p=new Path();p.addRoundRect(new RectF(x,y,r,b),radius,radius,Path.Direction.CW);shape(p,fill,NAVY,1.35f);
    }
    private void oval(float x,float y,float r,float b,int fill){
        Path p=new Path();p.addOval(new RectF(x,y,r,b),Path.Direction.CW);shape(p,fill,NAVY,1.35f);
    }
    private void money(float x,float y,float k){
        // Isometric stacks: green paper, individually ruled edges, pale wrapping band.
        poly(GREEN,x,y+10*k,x+26*k,y+18*k,x+52*k,y+3*k,x+26*k,y-5*k);
        poly(0xffb2d3a6,x,y+10*k,x+26*k,y+18*k,x+26*k,y+33*k,x,y+25*k);
        poly(GREEN_DARK,x+26*k,y+18*k,x+52*k,y+3*k,x+52*k,y+18*k,x+26*k,y+33*k);
        for(int j=1;j<=4;j++)line(0xff668d82,x,y+(10+j*3)*k,x+26*k,y+(18+j*3)*k,x+52*k,y+(3+j*3)*k);
        poly(PALE,x+12*k,y+14*k,x+19*k,y+16*k,x+45*k,y+1*k,x+38*k,y-1*k);
        poly(0xffa6cbdb,x+12*k,y+14*k,x+19*k,y+16*k,x+19*k,y+31*k,x+12*k,y+29*k);
        line(0xff7ba18d,x+4*k,y+9*k,x+25*k,y+15*k,x+34*k,y+10*k);
    }
    private void calculator(float x,float y){
        rect(x,y,x+29,y+57,5,PALE);rect(x+4,y+4,x+25,y+19,2,0xffd4e8e7);
        line(0xffaecbc9,x+8,y+15,x+20,y+15);
        for(int row=0;row<4;row++)for(int col=0;col<3;col++){
            float l=x+4+col*7.5f,t=y+24+row*7.4f;
            rect(l,t,l+5.5f,t+5.5f,1.1f,row==3&&col==2?MID:WHITE);
        }
    }
    private void chart(float x,float y,float w,float h){
        rect(x,y,x+w,y+h,4,WHITE);
        for(int j=1;j<=3;j++)line(GRID,x+9,y+h*j/4,x+w-7,y+h*j/4);
        line(NAVY,x+8,y+8,x+8,y+h-8,x+w-6,y+h-8);
        for(int j=0;j<4;j++){
            float l=x+13+j*(w-21)/4,top=y+h*(.65f-.13f*j);
            rect(l,top,l+(w-21)/4-3,y+h-8,1,j==3?MID:BLUE);
        }
        line(CYAN,x+14,y+h*.53f,x+w*.41f,y+h*.39f,x+w*.58f,y+h*.44f,x+w*.88f,y+h*.14f);
        poly(CYAN,x+w*.88f,y+h*.14f,x+w*.75f,y+h*.16f,x+w*.85f,y+h*.29f);
    }
    private void calendar(float x,float y,float w,float h){
        rect(x,y+7,x+w,y+h,5,WHITE);rect(x,y+7,x+w,y+19,3,0xff4e99b9);
        rect(x+w*.2f,y,x+w*.2f+4,y+13,2,WHITE);
        rect(x+w*.75f,y,x+w*.75f+4,y+13,2,WHITE);
        float dw=(w-12)/4,dh=(h-28)/3;
        for(int row=0;row<3;row++)for(int col=0;col<4;col++){
            float l=x+5+col*dw,t=y+23+row*dh;
            Path p=new Path();p.addRoundRect(new RectF(l,t,l+dw-2,t+dh-2),1,1,Path.Direction.CW);
            shape(p,0xffbfdce8,0xffbfdce8,.6f);
        }
        oval(x+w-24,y+h-24,x+w-4,y+h-4,CYAN);
        line(WHITE,x+w-19,y+h-14,x+w-14,y+h-9,x+w-8,y+h-19);
    }
    private void bottle(float cx,float y,float k,boolean main){
        float x=cx-17*k;
        Path body=new Path();body.moveTo(x+11*k,y+10*k);body.lineTo(x+23*k,y+10*k);
        body.lineTo(x+23*k,y+20*k);body.cubicTo(x+25*k,y+26*k,x+34*k,y+30*k,x+34*k,y+40*k);
        body.lineTo(x+34*k,y+83*k);body.quadTo(x+34*k,y+89*k,x+28*k,y+89*k);
        body.lineTo(x+6*k,y+89*k);body.quadTo(x,y+89*k,x,y+83*k);
        body.lineTo(x,y+40*k);body.cubicTo(x,y+30*k,x+9*k,y+26*k,x+11*k,y+20*k);body.close();
        shape(body,PALE,NAVY,1.25f);
        rect(x+9*k,y+4*k,x+25*k,y+12*k,2*k,0xff58a7c8);
        Path water=new Path();water.moveTo(x+1.5f*k,y+44*k);
        water.cubicTo(x+11*k,y+40*k,x+23*k,y+49*k,x+32.5f*k,y+44*k);
        water.lineTo(x+32.5f*k,y+82*k);water.quadTo(x+32*k,y+87*k,x+27*k,y+87*k);
        water.lineTo(x+7*k,y+87*k);water.quadTo(x+2*k,y+87*k,x+1.5f*k,y+82*k);water.close();
        shape(water,0xffa9e0ee,0xff73bfd5,.65f);
        for(int j=0;j<3;j++)line(0xff81c7dc,x+4*k,y+(69+j*5)*k,x+30*k,y+(69+j*5)*k);
        rect(x+2*k,y+49*k,x+32*k,y+66*k,3*k,WHITE);
        Path drop=new Path();drop.moveTo(cx,y+51*k);drop.cubicTo(cx-2*k,y+55*k,cx-5*k,y+57*k,cx-5*k,y+60*k);
        drop.cubicTo(cx-5*k,y+66*k,cx+5*k,y+66*k,cx+5*k,y+60*k);
        drop.cubicTo(cx+5*k,y+57*k,cx+2*k,y+55*k,cx,y+51*k);drop.close();
        shape(drop,main?CYAN:BLUE,NAVY,.85f);
        line(0xfff6fdff,x+5*k,y+32*k,x+5*k,y+42*k);
        line(0xfff6fdff,x+7*k,y+76*k,x+7*k,y+82*k);
    }
    static Sample4NativeSketch create(Sample4MotionPlan.Beat beat){
        Sample4NativeSketch a=new Sample4NativeSketch();
        switch(beat.icon){
            case INVESTMENT:
                a.money(7,39,1.23f);a.money(28,25,1.03f);
                a.part();a.money(41,52,.93f);
                a.part();a.calculator(99,27);break;
            case EARNINGS:
                boolean monthly=beat.prefix().equals("हर महीने");
                if(monthly){
                    a.chart(4,13,81,66);a.part();a.calendar(78,44,51,50);
                }else a.chart(23,13,86,76);
                break;
            case WATER:
                a.bottle(66,5,1.0f,true);a.part();a.bottle(23,34,.64f,false);
                a.part();a.bottle(109,34,.64f,false);break;
            case ROADMAP:
                a.poly(PALE,18,25,47,15,84,27,115,16,115,78,84,89,47,77,18,88);
                a.line(NAVY,47,15,47,77);a.line(NAVY,84,27,84,89);
                a.part();a.line(CYAN,29,69,40,48,63,57,86,40,105,28);a.oval(98,21,111,34,BLUE);break;
            case WARNING:
                a.poly(GOLD,66,8,113,88,19,88);a.part();a.line(NAVY,66,34,66,61);a.oval(62,70,70,78,NAVY);break;
            case CALENDAR:
                a.calendar(22,10,88,84);break;
            case PURIFIER:
                a.rect(17,6,115,79,10,WHITE);a.rect(24,13,108,43,6,PALE);
                a.part();a.rect(29,23,48,63,5,BLUE);a.rect(56,23,75,63,5,PALE);a.rect(83,23,102,63,5,BLUE);
                a.line(CYAN,38,19,38,16,65,16,65,23);a.line(CYAN,65,63,65,67,92,67,92,63);
                a.part();a.rect(57,74,75,83,3,BLUE);a.line(CYAN,66,83,66,88);
                a.poly(PALE,53,85,79,85,76,98,56,98);break;
            case CAMERA:
                a.rect(15,28,85,68,8,PALE);a.part();a.oval(36,34,67,62,BLUE);a.oval(43,41,60,55,NAVY);
                a.poly(BLUE,85,38,113,24,113,72,85,59);a.line(NAVY,50,68,50,85,29,85);break;
            case TOOLS:
                a.poly(PALE,44,7,60,25,76,7,83,18,76,38,60,46,45,38,35,18);
                a.part();a.rect(54,43,66,94,4,BLUE);break;
            case CUSTOMER:
                a.oval(44,8,88,45,PALE);a.part();a.rect(28,49,104,92,19,BLUE);break;
            case STORE:
                a.rect(17,40,115,91,5,WHITE);a.poly(BLUE,8,40,25,14,107,14,124,40);
                a.part();a.rect(30,56,66,78,3,PALE);a.rect(83,52,104,91,3,PALE);break;
            case DECORATION:
                a.oval(14,9,52,55,BLUE);a.part();a.oval(77,10,115,54,GOLD);
                a.part();a.oval(47,29,83,72,RED);a.line(NAVY,33,55,65,91,96,54);a.line(NAVY,65,72,65,91);break;
        }
        if(a.parts.size()!=beat.componentCount())throw new IllegalStateException("Sketch component schedule mismatch");
        // Strip the unused view-box margin so the real illustration, not its invisible box,
        // occupies the requested screen area. Keep a little stroke padding.
        RectF bounds=new RectF(),tmp=new RectF();
        for(List<Shape> group:a.parts){
            RectF part=new RectF();
            for(Shape shape:group){
                shape.path.computeBounds(tmp,true);
                tmp.inset(-3f,-3f);
                if(part.isEmpty())part.set(tmp);else part.union(tmp);
            }
            a.partBounds.add(part);
            if(bounds.isEmpty())bounds.set(part);else bounds.union(part);
        }
        a.artworkBounds=bounds.isEmpty()?new RectF(0,0,VW,VH):bounds;
        return a;
    }
    float aspect(){return artworkBounds.width()/Math.max(1f,artworkBounds.height());}
    void draw(Canvas c,RectF dest,float progress){
        if(progress<=0)return;
        Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setStrokeJoin(Paint.Join.ROUND);p.setStrokeCap(Paint.Cap.ROUND);
        c.save();c.translate(dest.left,dest.top);
        float scale=Math.min(dest.width()/artworkBounds.width(),dest.height()/artworkBounds.height());
        c.translate((dest.width()-artworkBounds.width()*scale)/2f,(dest.height()-artworkBounds.height()*scale)/2f);
        c.scale(scale,scale);c.translate(-artworkBounds.left,-artworkBounds.top);
        for(int i=0;i<parts.size();i++){
            float q=Sample4PagePlan.partProgress(progress,i,parts.size());
            if(q<=0)continue;drawPart(c,p,parts.get(i),partBounds.get(i),q);
        }
        c.restore();
    }
    private static void drawPart(Canvas c,Paint p,List<Shape> group,RectF bounds,float q){
        float trace=Sample4PagePlan.ease(q/Sample4PagePlan.TRACE_FRACTION),total=0;
        for(Shape s:group)total+=s.length;
        if(trace<1){
            float remaining=trace*total;
            for(Shape s:group){
                if(s.length<=0)continue;float fraction=Math.max(0,Math.min(1,remaining/s.length));
                remaining-=s.length;if(fraction<=0)break;
                Path segment=new Path();s.measure.getSegment(0,s.length*fraction,segment,true);
                p.setStyle(Paint.Style.STROKE);p.setStrokeWidth(s.width);p.setColor(s.stroke);c.drawPath(segment,p);
            }
            return;
        }
        // Keep the completed line sketch visible while a diagonal colour wipe travels across
        // this component. Whole shapes are composited in authored order, so overlapping objects
        // never become transparent or redraw unrelated pixels.
        float fill=Sample4PagePlan.ease((q-Sample4PagePlan.TRACE_FRACTION)/(1-Sample4PagePlan.TRACE_FRACTION));
        if(fill<1){
            for(Shape s:group){p.setStyle(Paint.Style.STROKE);p.setStrokeWidth(s.width);p.setColor(s.stroke);c.drawPath(s.path,p);}
        }
        if(fill>0){
            c.save();
            if(fill<1){
                float slope=bounds.height()*.24f;
                float front=bounds.left-slope+fill*(bounds.width()+2*slope);
                Path wipe=new Path();wipe.moveTo(bounds.left-2*slope,bounds.top);
                wipe.lineTo(front+slope,bounds.top);wipe.lineTo(front-slope,bounds.bottom);
                wipe.lineTo(bounds.left-2*slope,bounds.bottom);wipe.close();
                c.clipRect(bounds);c.clipPath(wipe);
            }
            for(Shape s:group){
                if(s.fill!=0){p.setStyle(Paint.Style.FILL);p.setColor(s.fill);c.drawPath(s.path,p);}
                p.setStyle(Paint.Style.STROKE);p.setStrokeWidth(s.width);p.setColor(s.stroke);c.drawPath(s.path,p);
            }
            c.restore();
        }
    }
}
