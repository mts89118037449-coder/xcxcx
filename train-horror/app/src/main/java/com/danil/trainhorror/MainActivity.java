package com.danil.trainhorror;

import android.app.Activity;
import android.content.*;
import android.graphics.*;
import android.os.*;
import android.view.*;
import java.io.InputStream;
import java.util.*;

// Тонкая Android-обёртка: Canvas исполняет команды Render, касания — кнопки Render.
public class MainActivity extends Activity {
    Game game; GameView view; SharedPreferences prefs;
    String pressed=null; long lastT=0, downT=0; float downX=0,downY=0; boolean longFired=false;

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
            case "continue": if(game.hasActiveRun) game.state=Game.PLAY; break;
            case "help": game.state=Game.HELP; break;
            case "back": game.state=Game.MENU; break;
            case "pause": game.state=Game.MENU; break;
            case "go": game.state=Game.PLAY; game.enterWagon(game.wagon); break;
            case "keepsake": cycleKeepsake(); break;
            case "menu": game.state=Game.MENU; break;
            case "wagon0": game.wagonZero(); break;
            case "action": game.action(); break;
            case "attack": game.attack(); vibrate(30); break;
            case "attackbtn": { Game.Enemy near=null; float bd=1e9f;
                if(game.cur()!=null) for(Game.Enemy e:game.cur().enemies)
                    if(!e.dead&&e.loc==game.comp&&Math.abs(e.x-game.px)<bd){bd=Math.abs(e.x-game.px);near=e;}
                if(near!=null) game.tapEnemy(near);
                else { game.setAnim("no",0.45f); game.msg("Врага рядом нет."); }
                break; }
            case "blockbtn": game.block(); vibrate(20); break;
            case "dodgebtn": { Game.Enemy near=null; float bd=1e9f;
                if(game.cur()!=null) for(Game.Enemy e:game.cur().enemies)
                    if(!e.dead&&e.loc==game.comp&&Math.abs(e.x-game.px)<bd){bd=Math.abs(e.x-game.px);near=e;}
                game.dodge(near!=null&&near.x>game.px?-1:1); vibrate(25); break; }
            case "shoot": game.shoot(); vibrate(70); break;
            case "flash": game.toggleFlashlight(); break;
            case "hide": game.hide(); break;
            case "listen": game.listen(); break;
            case "lock": game.lockDoor(); break;
            case "barricade": game.barricade(); break;
            case "journal": if(game.state==Game.MENU){ game.state=Game.JOURNAL; break; } game.msg("Билет из пяти обрывков: ветеран ✦"+game.meta.truth[0]+" · жена ✦"+game.meta.truth[1]+" · дочь ✦"+game.meta.truth[2]+" · машинист ✦"+game.meta.truth[3]+" · труп ✦"+game.meta.truth[4]); break;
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
        Paint imgPaint=new Paint(Paint.FILTER_BITMAP_FLAG);
        Map<String,Bitmap> bitmaps=new HashMap<>();
        Bitmap bmp(String name){
            Bitmap b=bitmaps.get(name);
            if(b==null){
                try(InputStream in=getAssets().open(name+".png")){ b=BitmapFactory.decodeStream(in); }
                catch(Exception e){ b=Bitmap.createBitmap(2,2,Bitmap.Config.ARGB_8888); }
                bitmaps.put(name,b);
            }
            return b;
        }
        GameView(Context c){ super(c); setFocusable(true); }
        @Override protected void onDraw(Canvas cv){
            long now=System.nanoTime();
            float dt=lastT==0?0.016f:Math.min(0.05f,(now-lastT)/1e9f); lastT=now;
            if(downT>0&&!longFired&&game.state==Game.PLAY&&System.currentTimeMillis()-downT>450){
                longFired=true; pressed=null;
                if(game.hidden)game.holdBreath(); else if(game.enemyHere())game.block();
                else if(game.comp>=0)game.hide();
            }
            if("left".equals(pressed))game.move(-1,dt);
            if("right".equals(pressed))game.move(1,dt);
            game.tick(dt);
            if(game.vibrateMs>0){ vibrate(game.vibrateMs); game.vibrateMs=0; }
            float scale=Math.min(getWidth()/(float)Render.W,getHeight()/(float)Render.H);
            float ox=(getWidth()-Render.W*scale)/2, oy=(getHeight()-Render.H*scale)/2;
            cv.drawColor(0xFF05070A);
            cv.save(); cv.translate(ox,oy); cv.scale(scale,scale);
            for(DrawCmd d:Render.frame(game)){
                paint.setColor(d.color); paint.setStyle(Paint.Style.FILL);
                switch(d.type){
                    case DrawCmd.RECT: cv.drawRect(d.x,d.y,d.x+d.w,d.y+d.h,paint); break;
                    case DrawCmd.CIRCLE: cv.drawOval(d.x-d.w,d.y-d.h,d.x+d.w,d.y+d.h,paint); break;
                    case DrawCmd.POLY: { Path path=new Path(); path.moveTo(d.pts[0],d.pts[1]);
                        for(int i=2;i<d.pts.length;i+=2)path.lineTo(d.pts[i],d.pts[i+1]);
                        path.close(); cv.drawPath(path,paint); break; }
                    case DrawCmd.IMAGE: { Bitmap b=bmp(d.text); imgPaint.setAlpha(d.color);
                        RectF dst=new RectF(d.x,d.y,d.x+d.w,d.y+d.h);
                        if(d.size==1){ cv.save(); cv.scale(-1,1,d.x+d.w/2,0);
                            cv.drawBitmap(b,null,dst,imgPaint); cv.restore(); }
                        else cv.drawBitmap(b,null,dst,imgPaint);
                        break; }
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
                downT=System.currentTimeMillis(); downX=x; downY=y; longFired=false; pressed=null;
                // Маленькие иконки и кнопки меню/событий — первыми.
                for(Render.Btn b:Render.buttons(game)) if(b.draw&&b.hit(x,y)){
                    pressed=b.id; press(b.id); return true;
                }
                if(game.state!=Game.PLAY) return true;
                float gx=x/Render.W*1000f;
                // Тап по врагу — удар. Тап по Контролёру — ничего хорошего.
                if(game.cur()!=null) for(Game.Enemy en:game.cur().enemies){
                    if(!en.dead&&en.loc==game.comp&&Math.abs(en.x-gx)<110&&y>220){
                        game.tapEnemy(en); saveMeta(); return true;
                    }
                }
                if(game.hidden){ game.action(); return true; } // тап — вылезти
                // Тап по двери купе / выходу / полке / предмету: герой идёт туда и делает.
                if(game.smoking){
                    if(x>Render.W-260){ game.goTo(880,false); if(game.px>780){game.action(); saveMeta();} return true; }
                    if(x<260){ game.goTo(120,false); if(game.px<220){game.action(); saveMeta();} return true; }
                    game.action(); saveMeta(); return true;
                }
                if(game.comp<0){
                    // Тап по двери: издалека герой только подходит и останавливается,
                    // входит лишь повторным тапом, когда стоит у двери и видна кнопка «Войти».
                    for(int i=0;i<4;i++) if(Math.abs(Game.DOOR_X[i]-gx)<105&&y>110&&y<580){
                        if(Math.abs(game.px-Game.DOOR_X[i])<110){ game.action(); saveMeta(); }
                        else game.goTo(Game.DOOR_X[i],false);
                        return true;
                    }
                    if(gx>905||gx<95){
                        float end=gx>905?915:85;
                        if(Math.abs(game.px-end)<60){ game.action(); saveMeta(); }
                        else game.goTo(end,false);
                        return true;
                    }
                    if(game.cur()!=null) for(Game.Loot l:game.cur().loot)
                        if(!l.taken&&l.comp==game.comp&&Math.abs(l.x-gx)<95&&y>340){ game.goTo(l.x,true); return true; }
                } else {
                    // Дверь ВЫХОД справа: издалека подойти, у двери тап — выйти.
                    if(x>1010&&y>90){
                        if(game.px>Game.EXIT_X-160){ game.action(); saveMeta(); }
                        else game.goTo(Game.EXIT_X,false);
                        return true;
                    }
                    if(y>400&&x<430){ game.hide(); return true; }        // полка/иконка слева
                    if(x>520&&x<760&&y>260&&y<470){ if(!game.compActionLabel().isEmpty())game.doCompAction(); else game.readNote(); saveMeta(); return true; } // действие купе
                    if(game.cur()!=null) for(Game.Loot l:game.cur().loot)
                        if(!l.taken&&l.comp==game.comp&&Math.abs(l.x-gx)<95&&y>340){ game.goTo(l.x,true); return true; }
                }
                // Бока экрана: нажал слева — идёшь влево, справа — вправо.
                // В бою короткий тап в сторону от врага — уклонение.
                int dir=x<Render.W/2?-1:1;
                if(game.enemyHere()){
                    Game.Enemy near=null; float bd=1e9f;
                    for(Game.Enemy en:game.cur().enemies) if(!en.dead&&en.loc==game.comp&&Math.abs(en.x-game.px)<bd){bd=Math.abs(en.x-game.px);near=en;}
                    if(near!=null&&bd<230&&dir==(near.x>game.px?-1:1)){ game.dodge(dir); vibrate(25); return true; }
                }
                pressed=dir<0?"left":"right"; game.destX=-1; game.pendingAttack=false;
                game.move(dir,0.045f); // мгновенный отклик, без ожидания кадра
            } else if(e.getAction()==MotionEvent.ACTION_MOVE){
                // Удержание без свайпов: в бою блок, в прятках не дышать.
                if(!longFired&&System.currentTimeMillis()-downT>450){
                    longFired=true; pressed=null;
                    if(game.hidden) game.holdBreath(); else if(game.enemyHere()) game.block();
                    else if(game.comp>=0) game.hide();
                }
            } else if(e.getAction()==MotionEvent.ACTION_UP||e.getAction()==MotionEvent.ACTION_CANCEL){
                pressed=null; downT=0;
            }
            return true;
        }
    }
}
