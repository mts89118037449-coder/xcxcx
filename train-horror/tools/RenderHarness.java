import com.danil.trainhorror.*;
import java.awt.*;
import java.awt.image.BufferedImage;
import java.io.File;
import java.util.*;
import javax.imageio.ImageIO;

// Офскрин-рендер тех же команд, что рисует телефон: проверка экранов глазами.
public class RenderHarness {
    static Map<String,BufferedImage> imgs=new HashMap<>();
    static BufferedImage bmp(String name) throws Exception {
        BufferedImage b=imgs.get(name);
        if(b==null){ b=ImageIO.read(new File("app/src/main/assets/"+name+".png")); imgs.put(name,b); }
        return b;
    }
    static void shot(Game g,String name) throws Exception {
        BufferedImage img=new BufferedImage(Render.W,Render.H,BufferedImage.TYPE_INT_RGB);
        Graphics2D c=img.createGraphics();
        c.setRenderingHint(RenderingHints.KEY_ANTIALIASING,RenderingHints.VALUE_ANTIALIAS_ON);
        for(DrawCmd d:Render.frame(g)){
            c.setColor(new Color(d.color,true));
            switch(d.type){
                case DrawCmd.RECT: c.fillRect((int)d.x,(int)d.y,(int)d.w,(int)d.h); break;
                case DrawCmd.ROUND_RECT: c.fillRoundRect((int)d.x,(int)d.y,(int)d.w,(int)d.h,(int)(d.radius*2),(int)(d.radius*2)); break;
                case DrawCmd.ROUND_RECT_STROKE: {
                    Stroke oldStroke = c.getStroke();
                    c.setStroke(new BasicStroke(Math.max(1,d.size)));
                    c.drawRoundRect((int)d.x,(int)d.y,(int)d.w,(int)d.h,(int)(d.radius*2),(int)(d.radius*2));
                    c.setStroke(oldStroke);
                    break;
                }
                case DrawCmd.CIRCLE: c.fillOval((int)(d.x-d.w),(int)(d.y-d.h),(int)(d.w*2),(int)(d.h*2)); break;
                case DrawCmd.POLY: { int n=d.pts.length/2; int[] xs=new int[n],ys=new int[n];
                    for(int i=0;i<n;i++){xs[i]=(int)d.pts[i*2];ys[i]=(int)d.pts[i*2+1];}
                    c.fillPolygon(xs,ys,n); break; }
                case DrawCmd.IMAGE: { BufferedImage b=bmp(d.text);
                    Composite old=c.getComposite();
                    c.setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER,d.color/255f));
                    if(d.size==1) c.drawImage(b,(int)(d.x+d.w),(int)d.y,(int)-d.w,(int)d.h,null);
                    else c.drawImage(b,(int)d.x,(int)d.y,(int)d.w,(int)d.h,null);
                    c.setComposite(old); break; }
                case DrawCmd.LINE: c.setStroke(new BasicStroke(d.size)); c.drawLine((int)d.x,(int)d.y,(int)d.w,(int)d.h); break;
                case DrawCmd.TEXT:
                    c.setFont(new Font("SansSerif",d.bold?Font.BOLD:Font.PLAIN,d.size));
                    int x=(int)d.x;
                    if(d.center)x-=c.getFontMetrics().stringWidth(d.text)/2;
                    c.drawString(d.text,x,(int)d.y); break;
            }
        }
        c.dispose();
        File f=new File(name); f.getParentFile().mkdirs();
        ImageIO.write(img,"png",f);
        System.out.println("render "+name);
    }
    public static void main(String[] args) throws Exception {
        String dir=args.length>0?args[0]:"build/renders";
        Game.Meta meta=new Game.Meta();
        meta.tickets=23; meta.runs=4; meta.wins=1; meta.deaths=3;
        meta.truth[0]=3; meta.truth[1]=2; meta.keepsake[1]=true; meta.chosenKeepsake=1;
        meta.verbs[0]=true; meta.verbs[3]=true; meta.lastDeathWagon=14;
        Game g=new Game(meta,7);
        shot(g,dir+"/01-menu.png");
        g.state=Game.HELP; shot(g,dir+"/02-help.png");
        g.state=Game.JOURNAL; shot(g,dir+"/03-journal.png");
        g.startRun(); g.scenario=2;
        shot(g,dir+"/04-intro.png");
        g.state=Game.PLAY; g.enterWagon(g.wagon); g.bannerT=0; g.msgT=0; g.transitionT=0;
        g.px=Game.DOOR_X[1]; g.displayPx=Game.DOOR_X[1]; // герой у двери купе 2
        shot(g,dir+"/05-corridor.png");
        g.cur().enemies.add(new Game.Enemy(-1,g.px+260,50,0,10));
        g.mWagon=g.wagon; g.mLoc=-1; g.mX=g.px+430; g.bannerT=0; g.msgT=0;
        Game.Enemy foe=g.cur().enemies.get(g.cur().enemies.size()-1);
        foe.flashT=0.25f; foe.staggerT=0.3f; g.attackT=0.2f; g.facing=1;
        g.floatText(foe.x,235,"-18",0xFFFFD94D);
        shot(g,dir+"/06-combat.png");
        g.attackT=0; g.comp=1; g.px=500; g.displayPx=500; g.hidden=false;
        g.mWagon=g.wagon+3; g.cur().loot.add(new Game.Loot(1,430,"key"));
        shot(g,dir+"/07-compartment.png");
        g.hidden=true; g.mWagon=g.wagon; g.mLoc=1; g.mX=640;
        shot(g,dir+"/08-hide.png");
        g.hidden=false; g.flashlight=false; g.battery=0; g.mWagon=g.wagon+3;
        shot(g,dir+"/09-dark.png");
        g.flashlight=true; g.battery=70; g.triggerEvent(); g.eventT=0;
        shot(g,dir+"/10-event.png");
        g.state=Game.PLAY; g.comp=-1; g.wagon=1; g.locomotive(); g.eventT=0;
        shot(g,dir+"/11-locomotive.png");
        g.chooseEvent(0);
        shot(g,dir+"/12-end-win.png");
        Game g2=new Game(new Game.Meta(),3); g2.startRun(); g2.state=Game.PLAY;
        g2.die("Контролёр нашёл тебя в купе.");
        shot(g2,dir+"/13-end-death.png");
    }
}
