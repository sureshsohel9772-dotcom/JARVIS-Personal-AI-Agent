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
    static Sample4NativeSketch create(Sample4RecoveryPlan.Icon icon){
        Sample4NativeSketch a=new Sample4NativeSketch();
        switch(icon){
            case ROADMAP:
                a.poly(PALE,8,25,34,15,67,27,92,16,92,78,67,89,34,77,8,88);
                a.line(NAVY,34,15,34,77);a.line(NAVY,67,27,67,89);a.line(CYAN,18,70,28,48,47,56,69,40,82,28);a.oval(76,22,88,34,BLUE);break;
            case INVESTMENT:
                a.poly(GREEN,7,41,32,23,79,34,54,53,7,41);
                a.poly(0xff91b9a4,7,41,54,53,79,34,79,57,54,76,7,64);
                a.poly(WHITE,24,45,36,48,60,29,47,27);
                a.line(NAVY,7,51,54,63,79,44);a.line(NAVY,54,53,54,76);
                a.rect(68,48,94,91,5,PALE);a.rect(73,54,89,65,2,WHITE);
                for(int y=70;y<=82;y+=6)for(int x=74;x<=86;x+=6)a.rect(x,y,x+4,y+4,1,BLUE);
                a.oval(41,69,62,90,GOLD);break;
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
                a.poly(PALE,36,13,64,13,64,26,78,38,82,52,82,86,74,91,26,91,18,86,18,52,22,38,36,26);
                a.rect(34,8,66,20,4,BLUE);a.poly(BLUE,22,55,40,52,58,56,78,52,78,85,73,89,27,89,22,85);
                a.rect(20,64,80,79,5,WHITE);a.poly(CYAN,50,66,45,72,50,77,55,72);break;
            case PURIFIER:
                a.rect(8,15,92,68,10,WHITE);a.rect(15,23,85,46,6,PALE);
                a.oval(65,28,77,40,CYAN);a.rect(44,67,56,79,2,BLUE);a.line(CYAN,50,79,50,91);
                a.poly(PALE,35,79,65,79,62,96,38,96);break;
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
        float trace=Math.min(1,progress/0.70f),remain=trace*shapes.size();
        if(progress<1){
            for(Shape s:shapes){
                float q=Math.max(0,Math.min(1,remain--));if(q<=0)break;
                PathMeasure pm=new PathMeasure(s.path,false);Path part=new Path();
                pm.getSegment(0,pm.getLength()*q,part,true);
                p.setStyle(Paint.Style.STROKE);p.setStrokeWidth(s.width);p.setColor(s.stroke);c.drawPath(part,p);
            }
        }
        if(progress>.70f){
            int alpha=(int)(255*Sample4PagePlan.ease((progress-.70f)/.30f));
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
