package com.danil.trainhorror;

import android.app.Activity;
import android.content.*;
import android.graphics.*;
import android.os.*;
import android.view.*;

// Тонкая Android-обёртка: Canvas исполняет команды Render, касания — кнопки Render.
public class MainActivity extends Activity {
    Game game; GameView view; SharedPreferences prefs;
    String pressed=null; long lastT=0;

    @Override protected void onCreate(Bundle b){
        super.onCreate(b);
        prefs=getSharedPreferences("train_horror",MODE_PRIVATE);
        game=new Game(Game.Meta.parse(prefs.getString("meta","")),System.nanoTime());
        view=new GameView(this);
        setContentView(view);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    }
    void saveMeta(){ prefs.edit().putString("meta",game.meta.serialize()).apply(); }
    @Override protected void onPause(){ super.onPause(); saveMeta(); }

    void press(String id){
        if(id==null)return;
        switch(id){
            case "start": game.startRun(); break;
            case "go": game.state=Game.PLAY; game.enterWagon(game.wagon); break;
            case "keepsake": cycleKeepsake(); break;
            case "menu": game.state=Game.MENU; break;
            case "wagon0": game.wagonZero(); break;
            case "action": game.action(); break;
            case "attack": game.attack(); vibrate(30); break;
            case "shoot": game.shoot(); vibrate(70); break;
            case "flash": game.toggleFlashlight(); break;
            case "hide": game.hide(); break;
            case "listen": game.listen(); break;
            case "lock": game.lockDoor(); break;
            case "barricade": game.barricade(); break;
            case "food": game.useFood(); break;
            case "med": game.useMed(); break;
            case "ev0": game.chooseEvent(0); break;
            case "ev1": game.chooseEvent(1); break;
            case "ev2": game.chooseEvent(2); break;
            default:
                if(id.startsWith("up")) buyUpgrade(id.charAt(2)-'0');
                if(id.startsWith("verb")) buyVerb(id.charAt(4)-'0');
        }
        saveMeta();
    }
    void cycleKeepsake(){
        int cur=game.meta.chosenKeepsake;
        for(int i=1;i<=6;i++){
            int n=cur+i; if(n>4)n=-1;
            if(n==-1||game.meta.keepsake[n]){ game.meta.chosenKeepsake=n; break; }
        }
    }
    void buyUpgrade(int i){
        int cost=5+game.meta.upgrades[i]*5;
        if(game.meta.upgrades[i]<3&&game.meta.tickets>=cost){
            game.meta.tickets-=cost; game.meta.upgrades[i]++; vibrate(40);
        }
    }
    void buyVerb(int i){
        if(!game.meta.verbs[i]&&game.meta.tickets>=Game.VERB_COST[i]){
            game.meta.tickets-=Game.VERB_COST[i]; game.meta.verbs[i]=true; vibrate(40);
        }
    }
    void vibrate(long ms){
        try{ Vibrator v=(Vibrator)getSystemService(VIBRATOR_SERVICE);
            if(v!=null)v.vibrate(VibrationEffect.createOneShot(ms,VibrationEffect.DEFAULT_AMPLITUDE));
        }catch(Exception ignored){}
    }

    class GameView extends View {
        Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);
        GameView(Context c){ super(c); setFocusable(true); }
        @Override protected void onDraw(Canvas cv){
            long now=System.nanoTime();
            float dt=lastT==0?0.016f:Math.min(0.05f,(now-lastT)/1e9f); lastT=now;
            if("left".equals(pressed))game.move(-1,dt);
            if("right".equals(pressed))game.move(1,dt);
            game.tick(dt);
            float scale=Math.min(getWidth()/(float)Render.W,getHeight()/(float)Render.H);
            float ox=(getWidth()-Render.W*scale)/2, oy=(getHeight()-Render.H*scale)/2;
            cv.drawColor(0xFF05070A);
            cv.save(); cv.translate(ox,oy); cv.scale(scale,scale);
            for(DrawCmd d:Render.frame(game)){
                paint.setColor(d.color); paint.setStyle(Paint.Style.FILL);
                switch(d.type){
                    case DrawCmd.RECT: cv.drawRect(d.x,d.y,d.x+d.w,d.y+d.h,paint); break;
                    case DrawCmd.CIRCLE: cv.drawCircle(d.x,d.y,d.w,paint); break;
                    case DrawCmd.LINE: paint.setStrokeWidth(d.size); paint.setStyle(Paint.Style.STROKE);
                        cv.drawLine(d.x,d.y,d.w,d.h,paint); break;
                    case DrawCmd.TEXT:
                        paint.setTextSize(d.size);
                        paint.setTypeface(d.bold?Typeface.DEFAULT_BOLD:Typeface.DEFAULT);
                        paint.setTextAlign(d.center?Paint.Align.CENTER:Paint.Align.LEFT);
                        cv.drawText(d.text,d.x,d.y,paint); break;
                }
            }
            cv.restore();
            postInvalidateDelayed(16);
        }
        @Override public boolean onTouchEvent(MotionEvent e){
            float scale=Math.min(getWidth()/(float)Render.W,getHeight()/(float)Render.H);
            float ox=(getWidth()-Render.W*scale)/2, oy=(getHeight()-Render.H*scale)/2;
            float x=(e.getX()-ox)/scale, y=(e.getY()-oy)/scale;
            if(e.getAction()==MotionEvent.ACTION_DOWN){
                for(Render.Btn b:Render.buttons(game)) if(b.hit(x,y)){
                    pressed=b.id;
                    if(!b.id.equals("left")&&!b.id.equals("right"))press(b.id);
                    break;
                }
            } else if(e.getAction()==MotionEvent.ACTION_UP||e.getAction()==MotionEvent.ACTION_CANCEL){
                pressed=null;
            }
            return true;
        }
    }
}
