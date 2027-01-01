package com.danil.trainhorror;

// Одна команда отрисовки. Android исполняет её через Canvas,
// офскрин-рендер для проверки — через RenderDump/render_preview.py (или AWT).
// IMAGE: text — имя ассета без .png, x/y — левый верхний угол, w/h — размер,
//        color — альфа 0..255, size=1 — зеркалить по горизонтали.
// CIRCLE: w/h — радиусы по x/y (эллипс-тень, свечение).
// POLY: pts — x1,y1,x2,y2,... (конус фонаря).
// ROUND_RECT: radius — радиус скругления углов.
// ROUND_RECT_STROKE: radius — радиус скругления, size — толщина линии.
public class DrawCmd {
    public static final int RECT=0, TEXT=1, CIRCLE=2, LINE=3, IMAGE=4, POLY=5,
        ROUND_RECT=6, ROUND_RECT_STROKE=7;
    public int type, color, size;
    public float x,y,w,h,radius;
    public String text;
    public boolean bold, center;
    public float[] pts;
    private DrawCmd(int t,float x,float y,float w,float h,int c){type=t;this.x=x;this.y=y;this.w=w;this.h=h;color=c;}
    public static DrawCmd rect(float x,float y,float w,float h,int c){return new DrawCmd(RECT,x,y,w,h,c);}
    public static DrawCmd roundRect(float x,float y,float w,float h,float r,int c){
        DrawCmd d=new DrawCmd(ROUND_RECT,x,y,w,h,c); d.radius=r; return d; }
    public static DrawCmd roundRectStroke(float x,float y,float w,float h,float r,int c,int size){
        DrawCmd d=new DrawCmd(ROUND_RECT_STROKE,x,y,w,h,c); d.radius=r; d.size=size; return d; }
    public static DrawCmd circle(float x,float y,float r,int c){return new DrawCmd(CIRCLE,x,y,r,r,c);}
    public static DrawCmd ellipse(float x,float y,float rx,float ry,int c){return new DrawCmd(CIRCLE,x,y,rx,ry,c);}
    public static DrawCmd line(float x,float y,float x2,float y2,int c,int size){
        DrawCmd d=new DrawCmd(LINE,x,y,x2,y2,c); d.size=size; return d; }
    public static DrawCmd text(String s,float x,float y,int size,int c,boolean bold,boolean center){
        DrawCmd d=new DrawCmd(TEXT,x,y,0,0,c); d.text=s; d.size=size; d.bold=bold; d.center=center; return d; }
    public static DrawCmd image(String name,float x,float y,float w,float h,boolean flip,int alpha){
        DrawCmd d=new DrawCmd(IMAGE,x,y,w,h,alpha); d.text=name; d.size=flip?1:0; return d; }
    public static DrawCmd poly(float[] pts,int c){ DrawCmd d=new DrawCmd(POLY,0,0,0,0,c); d.pts=pts; return d; }
}
