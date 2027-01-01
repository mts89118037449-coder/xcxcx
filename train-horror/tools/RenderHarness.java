import com.danil.trainhorror.*;
import java.awt.*;
import java.awt.image.BufferedImage;
import java.io.File;
import javax.imageio.ImageIO;

// Офскрин-рендер тех же команд, что рисует телефон: проверка экранов глазами.
public class RenderHarness {
    static void shot(Game g,String name) throws Exception {
        BufferedImage img=new BufferedImage(Render.W,Render.H,BufferedImage.TYPE_INT_RGB);
        Graphics2D c=img.createGraphics();
        c.setRenderingHint(RenderingHints.KEY_ANTIALIASING,RenderingHints.VALUE_ANTIALIAS_ON);
        for(DrawCmd d:Render.frame(g)){
            c.setColor(new Color(d.color,true));
            switch(d.type){
                case DrawCmd.RECT: c.fillRect((int)d.x,(int)d.y,(int)d.w,(int)d.h); break;
                case DrawCmd.CIRCLE: c.fillOval((int)(d.x-d.w),(int)(d.y-d.w),(int)(d.w*2),(int)(d.w*2)); break;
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
        g.startRun(); g.scenario=1;
        shot(g,dir+"/02-intro.png");
        g.state=Game.PLAY; g.enterWagon(g.wagon); g.bannerT=0; g.msgT=0;
        g.cur().enemies.add(new Game.Enemy(-1,g.px+260,50,0,10));
        shot(g,dir+"/03-corridor.png");
        g.comp=1; g.px=500; g.hidden=true;
        g.mWagon=g.wagon; g.mLoc=1; g.mX=640;
        shot(g,dir+"/04-compartment-hide.png");
        g.hidden=false; g.triggerEvent();
        shot(g,dir+"/05-event.png");
        g.state=Game.PLAY; g.wagon=1; g.locomotive();
        shot(g,dir+"/06-locomotive.png");
        g.chooseEvent(0);
        shot(g,dir+"/07-end.png");
    }
}
