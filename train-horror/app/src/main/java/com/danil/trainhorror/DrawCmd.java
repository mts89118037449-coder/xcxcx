package com.danil.trainhorror;

// Одна команда отрисовки. Android исполняет её через Canvas,
// офскрин-рендер — через RenderDump/render_preview.py (или AWT RenderHarness).
// IMAGE: text — имя ассета без .png, x/y — левый верхний угол, w/h — размер,
//        color — альфа 0..255, size=1 — зеркалить по горизонтали.
//        rot != 0 — поворот вокруг (pivotX, pivotY) в градусах по часовой стрелке.
// CIRCLE: w/h — радиусы по x/y (эллипс-тень, свечение).
// POLY: pts — x1,y1,x2,y2,... (конус фонаря, иконки).
// ROUND_RECT / ROUND_RECT_STROKE: radius — радиус скругления углов.
public class DrawCmd {
    public static final int RECT=0, TEXT=1, CIRCLE=2, LINE=3, IMAGE=4, POLY=5,
        ROUND_RECT=6, ROUND_RECT_STROKE=7, CLIP_PUSH=8, CLIP_POP=9;
    public int type, color, size;
    public float x,y,w,h,radius;
    public String text;
    public boolean bold, center, serif;
    public float rot, pivotX, pivotY;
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
        DrawCmd d=new DrawCmd(TEXT,x,y,0,0,c); d.text=s; d.size=size; d.bold=bold; d.center=center; d.serif=false; return d; }
    public static DrawCmd textSerif(String s,float x,float y,int size,int c,boolean bold,boolean center){
        DrawCmd d=new DrawCmd(TEXT,x,y,0,0,c); d.text=s; d.size=size; d.bold=bold; d.center=center; d.serif=true; return d; }
    public static DrawCmd image(String name,float x,float y,float w,float h,boolean flip,int alpha){
        DrawCmd d=new DrawCmd(IMAGE,x,y,w,h,alpha); d.text=name; d.size=flip?1:0; return d; }
    public static DrawCmd imageXform(String name,float x,float y,float w,float h,boolean flip,int alpha,float rotDeg,float pivotX,float pivotY){
        DrawCmd d=new DrawCmd(IMAGE,x,y,w,h,alpha); d.text=name; d.size=flip?1:0;
        d.rot=rotDeg; d.pivotX=pivotX; d.pivotY=pivotY; return d; }
    public static DrawCmd poly(float[] pts,int c){ DrawCmd d=new DrawCmd(POLY,0,0,0,0,c); d.pts=pts; return d; }
    public static DrawCmd clipPush(float x,float y,float w,float h){ return new DrawCmd(CLIP_PUSH,x,y,w,h,0); }
    public static DrawCmd clipPop(){ return new DrawCmd(CLIP_POP,0,0,0,0,0); }
}
