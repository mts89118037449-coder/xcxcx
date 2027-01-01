package com.danil.trainhorror;

// Одна команда отрисовки. Android исполняет её через Canvas,
// офскрин-рендер для проверки — через AWT. Картинка одна и та же.
public class DrawCmd {
    public static final int RECT=0, TEXT=1, CIRCLE=2, LINE=3;
    public int type, color, size;
    public float x,y,w,h;
    public String text;
    public boolean bold, center;
    private DrawCmd(int t,float x,float y,float w,float h,int c){type=t;this.x=x;this.y=y;this.w=w;this.h=h;color=c;}
    public static DrawCmd rect(float x,float y,float w,float h,int c){return new DrawCmd(RECT,x,y,w,h,c);}
    public static DrawCmd circle(float x,float y,float r,int c){return new DrawCmd(CIRCLE,x,y,r,r,c);}
    public static DrawCmd line(float x,float y,float x2,float y2,int c,int size){
        DrawCmd d=new DrawCmd(LINE,x,y,x2,y2,c); d.size=size; return d; }
    public static DrawCmd text(String s,float x,float y,int size,int c,boolean bold,boolean center){
        DrawCmd d=new DrawCmd(TEXT,x,y,0,0,c); d.text=s; d.size=size; d.bold=bold; d.center=center; return d; }
}
