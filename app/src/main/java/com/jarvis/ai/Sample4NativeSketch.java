package com.jarvis.ai;

import android.graphics.*;
import java.util.*;

/** Independent vector icons; outline is traced before the colour fill. No raster text. */
final class Sample4NativeSketch {
    private static final int NAVY=0xff254665,CYAN=0xff04add2,PALE=0xffdff2f8,WHITE=0xfff8fcfe,BLUE=0xff7dcee6,GREEN=0xffd5e8bf,GOLD=0xffffd784,RED=0xffe7a09a;
    private static class Shape{
        final Path path; final int fill,stroke; final float width;
        Shape(Path p,int f,int s,float w){path=p;fill=f;stroke=s;width=w;}
    }
    private final List<Shape> shapes=new ArrayList<>();
    private Sample4NativeSketch(){}
    private void poly(int fill,float...xy){
        Path p=new Path();p.moveTo(xy[0],xy[1]);for(int i=2;i<xy.length;i+=2)p.lineTo(xy[i],xy[i+1]);p.close();shapes.add(new Shape(p,fill,NAVY,2.3f));
    }
    private void line(int color,float...xy){
        Path p=new Path();p.moveTo(xy[0],xy[1]);for(int i=2;i<xy.length;i+=2)p.lineTo(xy[i],xy[i+1]);shapes.add(new Shape(p,0,color,2.6f));
    }
    private void rect(float x,float y,float r,float b,float radius,int fill){
        Path p=new Path();p.addRoundRect(new RectF(x,y,r,b),radius,radius,Path.Direction.CW);shapes.add(new Shape(p,fill,NAVY,2.3f));
    }
    private void oval(float x,float y,float r,float b,int fill){
        Path p=new Path();p.addOval(new RectF(x,y,r,b),Path.Direction.CW);shapes.add(new Shape(p,fill,NAVY,2.3f));
    }
    private void moneyBundle(float x,float y,float k){
        poly(0xffa8cab4,x,y+10*k,x+26*k,y+18*k,x+52*k,y+3*k,x+26*k,y-5*k);
        poly(GREEN,x,y+10*k,x+26*k,y+18*k,x+26*k,y+33*k,x,y+25*k);
        poly(0xff91b9a4,x+26*k,y+18*k,x+52*k,y+3*k,x+52*k,y+18*k,x+26*k,y+33*k);
        poly(WHITE,x+9*k,y+13*k,x+17*k,y+16*k,x+43*k,y+1*k,x+35*k,y-1*k);
        line(NAVY,x,y+15*k,x+26*k,y+23*k,x+52*k,y+8*k);
        line(NAVY,x,y+20*k,x+26*k,y+28*k,x+52*k,y+13*k);
    }
    private void bottle(float x,float y,float k){
        poly(PALE,x+5*k,y+10*k,x+19*k,y+10*k,x+19*k,y+17*k,x+24*k,y+26*k,x+24*k,y+57*k,x+20*k,y+60*k,x+4*k,y+60*k,x,y+57*k,x,y+26*k,x+5*k,y+17*k);
        rect(x+4*k,y+4*k,x+20*k,y+12*k,2*k,BLUE);
        rect(x+1*k,y+36*k,x+23*k,y+51*k,2*k,WHITE);
        line(CYAN,x+5*k,y+44*k,x+19*k,y+44*k);
    }
    static Sample4NativeSketch create(Sample4RecoveryPlan.Icon icon){
        Sample4NativeSketch a=new Sample4NativeSketch();
        switch(icon){
            case ROADMAP:
                a.poly(PALE,8,25,34,15,67,27,92,16,92,78,67,89,34,77,8,88);
                a.line(NAVY,34,15,34,77);a.line(NAVY,67,27,67,89);a.line(CYAN,18,70,28,48,47,56,69,40,82,28);a.oval(76,22,88,34,BLUE);break;
            case INVESTMENT:
                // Three neatly offset bundles, then calculator; no AI-generated digits.
                a.moneyBundle(8,37,1.0f);a.moneyBundle(18,22,.92f);a.moneyBundle(29,8,.86f);
                a.rect(65,32,94,88,5,PALE);a.rect(70,38,89,51,2,WHITE);
                for(int y=56;y<=75;y+=9)for(int x=71;x<=85;x+=7)a.rect(x,y,x+4.8f,y+5.8f,1,BLUE);
                a.oval(42,66,64,87,GOLD);a.oval(45,68,61,82,0xffffe7b4);break;
            case EARNINGS:
                a.rect(7,13,94,86,7,WHITE);a.line(NAVY,16,25,16,76,85,76);
                a.rect(23,57,34,76,2,PALE);a.rect(39,44,50,76,2,BLUE);a.rect(55,30,66,76,2,BLUE);a.rect(71,20,82,76,2,CYAN);
                a.line(CYAN,23,49,43,34,54,39,79,17);a.poly(CYAN,79,17,69,18,78,27);break;
            case WARNING:
                a.poly(GOLD,50,10,94,87,6,87);a.line(NAVY,50,35,50,61);a.oval(46,69,54,77,NAVY);break;
            case CALENDAR:
                a.rect(10,23,90,87,7,WHITE);a.rect(10,23,90,42,5,BLUE);a.rect(24,13,30,32,3,PALE);a.rect(70,13,76,32,3,PALE);
                for(int y=49;y<=72;y+=11)for(int x=22;x<=72;x+=13)a.rect(x,y,x+7,y+6,1,PALE);
                a.oval(65,61,95,91,CYAN);a.line(WHITE,73,75,79,81,88,69);break;
            case WATER:
                a.poly(PALE,40,5,60,5,60,17,75,29,79,47,79,85,73,92,27,92,21,85,21,47,25,29,40,17);
                a.rect(38,3,62,13,3,BLUE);
                a.poly(BLUE,25,53,39,50,60,54,75,50,75,85,70,89,30,89,25,85);
                a.rect(24,57,76,75,5,WHITE);a.poly(CYAN,50,59,44,67,50,73,56,67);
                a.bottle(3,34,.78f);a.bottle(78,39,.72f);break;
            case PURIFIER:
                a.rect(8,9,92,77,10,WHITE);
                a.rect(15,17,85,44,6,PALE);
                a.rect(21,23,36,63,4,BLUE);a.rect(43,23,58,63,4,PALE);a.rect(65,23,80,63,4,BLUE);
                a.line(CYAN,28,20,28,17,50,17,50,22);a.line(CYAN,50,63,50,67,72,67,72,63);
                a.rect(43,72,57,81,3,BLUE);a.line(CYAN,50,81,50,87);
                a.poly(PALE,37,84,63,84,60,98,40,98);break;
            case CAMERA:
                a.rect(12,28,73,68,8,PALE);a.oval(34,35,58,59,BLUE);a.oval(40,41,52,53,NAVY);
                a.poly(BLUE,73,38,93,26,93,72,73,59);a.line(NAVY,42,68,42,83,26,83);break;
            case TOOLS:
                a.rect(37,42,51,94,4,BLUE);a.poly(PALE,30,8,44,25,58,8,65,18,57,38,45,45,33,38,22,18);break;
            case CUSTOMER:
                a.oval(32,10,68,46,PALE);a.rect(18,49,82,92,19,BLUE);break;
            case STORE:
                a.rect(12,40,88,91,5,WHITE);a.poly(BLUE,5,40,17,14,83,14,95,40);a.rect(24,56,51,78,3,PALE);a.rect(62,52,80,91,3,PALE);break;
            case DECORATION:
                a.oval(12,9,48,55,BLUE);a.oval(52,10,88,54,GOLD);a.oval(34,29,66,72,RED);a.line(NAVY,30,55,48,91,70,54);a.line(NAVY,50,72,48,91);break;
        }
        return a;
    }
    void draw(Canvas c,RectF dest,float progress){
        if(progress<=0)return;
        // One local Paint per surface call; full colour is drawn in authored stacking order.
        Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setStrokeJoin(Paint.Join.ROUND);p.setStrokeCap(Paint.Cap.ROUND);
        c.save();c.translate(dest.left,dest.top);c.scale(dest.width()/100f,dest.height()/100f);
        float trace=Math.min(1,progress/0.64f);
        float total=0;for(Shape s:shapes)total+=new PathMeasure(s.path,false).getLength();
        float remain=trace*total;
        if(progress<1){
            for(Shape s:shapes){
                PathMeasure pm=new PathMeasure(s.path,false);
                float length=pm.getLength();if(length<=0)continue;
                float q=Math.max(0,Math.min(1,remain/length));remain-=length;if(q<=0)break;
                Path part=new Path();
                pm.getSegment(0,pm.getLength()*q,part,true);
                p.setStyle(Paint.Style.STROKE);p.setStrokeWidth(s.width);p.setColor(s.stroke);c.drawPath(part,p);
            }
        }
        if(progress>.64f){
            int alpha=(int)(255*Sample4PagePlan.ease((progress-.64f)/.36f));
            int layer=c.saveLayerAlpha(0,0,100,100,alpha);
            for(Shape s:shapes){
                if(s.fill!=0){p.setStyle(Paint.Style.FILL);p.setColor(s.fill);c.drawPath(s.path,p);}
                p.setStyle(Paint.Style.STROKE);p.setStrokeWidth(s.width);p.setColor(s.stroke);c.drawPath(s.path,p);
            }
            c.restoreToCount(layer);
        }
        c.restore();
    }
}
