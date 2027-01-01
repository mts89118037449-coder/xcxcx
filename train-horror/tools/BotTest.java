import com.danil.trainhorror.*;
import java.util.*;

// Автопрохождение: бот играет по тем же правилам, что игрок —
// меню, новый забег, ходьба, двери купе, выход, подбор, действие купе,
// бой, прятки, вагоны до локомотива или смерти. Несколько забегов, разные сиды.
// Ловит: телепорты героя, выход за экран, повторы типов вагонов подряд,
// повторы обстановки купе и событий, тупики (забег не заканчивается).
public class BotTest {
    static int failures=0;
    static void fail(String s){ failures++; System.out.println("  FAIL "+s); }

    public static void main(String[] args){
        int runs=8, wins=0, deaths=0, bestWagon=99;
        for(int seed=1;seed<=runs;seed++){
            Game.Meta meta=new Game.Meta();
            Game g=new Game(meta,seed*1000+17);
            // Меню -> новый забег -> интро -> игра.
            if(g.state!=Game.MENU) fail("seed "+seed+": старт не в меню");
            g.startRun();
            if(g.state!=Game.INTRO) fail("seed "+seed+": после старта не интро");
            g.state=Game.PLAY; g.enterWagon(g.wagon); g.displayPx=g.px;
            int start=g.wagon;
            Set<String> seenEvents=new HashSet<>();
            List<Integer> wagonTypes=new ArrayList<>();
            int lastType=-1, steps=0, fights=0, hides=0, pickups=0, compActions=0, doors=0;
            boolean exercisedFirstWagon=false; Set<Integer> triedComps=new HashSet<>();
            float prevPx=g.px; int prevComp=g.comp, prevWagon=g.wagon; boolean prevSmoking=g.smoking;
            while(g.state!=Game.END&&steps<60000){
                steps++;
                float dt=0.05f;
                if(g.state==Game.EVENT){
                    if(g.currentEvent!=null&&!g.endingChoice){
                        if(seenEvents.contains(g.currentEvent.title))
                            fail("seed "+seed+": событие повторилось: "+g.currentEvent.title);
                        seenEvents.add(g.currentEvent.title);
                    }
                    g.chooseEvent(0); g.tick(dt); continue;
                }
                if(g.state!=Game.PLAY){ g.tick(dt); continue; }
                Game.Wagon w=g.cur();
                if(w==null){ fail("seed "+seed+": нет текущего вагона"); break; }
                if(w.type!=lastType){ wagonTypes.add(w.type); lastType=w.type; }
                // Уникальность купе внутри вагона.
                Set<Integer> decor=new HashSet<>();
                for(int d:w.decor) decor.add(d);
                if(decor.size()!=4) fail("seed "+seed+": обстановка купе повторяется в вагоне "+g.wagon);

                if(g.smoking){ if(g.destX<0)g.goTo(880,true); g.tick(dt);
                    prevPx=g.px; prevComp=g.comp; prevWagon=g.wagon; prevSmoking=g.smoking; continue; }
                boolean enemyHere=g.enemyHere();
                if(g.hidden){
                    // Под полкой ждём, пока монстр уйдёт или проверит.
                    g.holdBreath(); g.tick(dt);
                    if(g.mWagon!=g.wagon||g.mLoc!=g.comp){ if(steps%40==0)g.action(); }
                } else if(enemyHere){
                    Game.Enemy e=null;
                    for(Game.Enemy en:w.enemies) if(!en.dead&&en.loc==g.comp) e=en;
                    if(g.comp<0&&g.hp>=38&&e!=null&&Math.abs(e.x-g.px)>120){
                        if(g.destX<0)g.goTo(915,true); // в коридоре пробежать мимо
                    } else if(g.hp<38){ // убежать и лечиться, а не умирать геройски
                        if(g.med>0)g.useMed(); else if(g.food>0)g.useFood();
                        if(g.destX<0) g.goTo(g.comp>=0?Game.EXIT_X:915,g.comp>=0);
                    } else if(e!=null&&e.windup>0.3f&&g.blockT<=0){ g.block(); }
                    else if(e!=null&&g.destX<0&&!g.pendingAttack){ g.tapEnemy(e); fights++; }
                    g.tick(dt);
                } else if(g.comp>=0){
                    triedComps.add(g.comp);
                    // В купе: действие купе, подбор, прятки один раз, выход справа.
                    if(!g.compActionLabel().isEmpty()&&g.destX<0){ g.doCompAction(); compActions++; }
                    else {
                        Game.Loot loot=null;
                        for(Game.Loot l:w.loot) if(!l.taken&&l.comp==g.comp) loot=l;
                        if(loot!=null&&g.destX<0){ g.goTo(loot.x,true); pickups++; }
                        else if(g.destX<0){
                            if(hides==0&&g.wagon==start){ g.hide(); hides++; }
                            else g.goTo(Game.EXIT_X,true);
                        }
                    }
                    g.tick(dt);
                } else {
                    // Коридор: первый вагон — обойти все купе; дальше — к локомотиву,
                    // за ключом в купе, если переход закрыт.
                    boolean needKey=w.locked&&!w.unlocked&&g.keys==0;
                    if(g.destX<0){
                        if(!exercisedFirstWagon&&g.wagon==start){
                            int next=-1;
                            for(int i=0;i<4;i++) if(!triedComps.contains(i)){ next=i; break; }
                            if(next>=0){ g.goTo(Game.DOOR_X[next],true); doors++; }
                            else exercisedFirstWagon=true;
                        }
                        if(exercisedFirstWagon||g.wagon!=start){
                            if(needKey){
                                int kc=-1;
                                for(Game.Loot l:w.loot) if(l.kind.equals("key")&&!l.taken) kc=l.comp;
                                if(kc>=0){ g.goTo(Game.DOOR_X[kc],true); doors++; }
                                else g.goTo(915,true);
                            } else if(g.mWagon==g.wagon&&g.hp<50){
                                g.goTo(Game.DOOR_X[1],true); doors++; // спрятаться от Контролёра
                            } else g.goTo(915,true);
                        }
                    }
                    if(g.food>0&&g.hp<45) g.useFood();
                    g.tick(dt);
                }
                // Проверки каждый тик: герой на экране, без телепортов вне переходов.
                if(g.px<60||g.px>940) fail("seed "+seed+": герой за экраном px="+g.px);
                boolean transition=(g.comp!=prevComp)||(g.wagon!=prevWagon)||(g.smoking!=prevSmoking);
                if(!transition&&Math.abs(g.px-prevPx)>40)
                    fail("seed "+seed+": телепорт героя "+prevPx+" -> "+g.px);
                prevPx=g.px; prevComp=g.comp; prevWagon=g.wagon; prevSmoking=g.smoking;
                if(g.hp>100||g.sanity>100) fail("seed "+seed+": ресурсы вне диапазона");
            }
            if(g.state!=Game.END) fail("seed "+seed+": забег не завершился за "+steps+" шагов (тупик?)");
            // Типы вагонов не повторяются подряд.
            for(int i=1;i<wagonTypes.size();i++)
                if(wagonTypes.get(i).equals(wagonTypes.get(i-1)))
                    fail("seed "+seed+": тип вагона повторился подряд");
            bestWagon=Math.min(bestWagon,g.wagon);
            if(g.won)wins++; else deaths++;
            System.out.println("seed "+seed+": старт вагон "+start+" -> финал вагон "+g.wagon+
                (g.won?" ПОБЕДА":" смерть")+", шагов "+steps+", боёв "+fights+
                ", дверей "+doors+", действий купе "+compActions+", подборов "+pickups+
                ", пряток "+hides+", событий без повторов "+seenEvents.size()+
                ", типов вагонов "+wagonTypes.size());
        }
        System.out.println("ИТОГО: забегов "+runs+", побед "+wins+", смертей "+deaths+
            ", лучший вагон "+bestWagon+", провалов проверок "+failures);
        if(failures>0)System.exit(1);
    }
}
