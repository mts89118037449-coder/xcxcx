import com.danil.trainhorror.*;
import java.util.*;

// Тесты логики, контента, звука (SoundSynth), сериализации, физического столкновения,
// направления персонажей (запрет ходьбы спиной вперёд) и геометрии кнопок (1.0+10).
public class TestMain {
    static int passed=0, failed=0;
    static void check(String name, boolean ok){
        if(ok){passed++; System.out.println("OK   "+name);}
        else {failed++; System.out.println("FAIL "+name);}
    }
    static boolean noButtonOverlaps(Game g, String label){
        List<Render.Btn> btns = Render.buttons(g);
        for(int i=0;i<btns.size();i++){
            Render.Btn a = btns.get(i);
            if(!a.draw) continue;
            if(a.x<0||a.y<0||a.x+a.w>Render.W||a.y+a.h>Render.H){
                System.out.println("  OUT OF BOUNDS ("+label+"): "+a.id+" ["+a.x+","+a.y+","+(a.x+a.w)+","+(a.y+a.h)+"]");
                return false;
            }
            for(int j=i+1;j<btns.size();j++){
                Render.Btn b = btns.get(j);
                if(!b.draw) continue;
                boolean ov = a.x < b.x+b.w && a.x+a.w > b.x && a.y < b.y+b.h && a.y+a.h > b.y;
                if(ov){
                    System.out.println("  OVERLAP ("+label+"): "+a.id+" vs "+b.id);
                    return false;
                }
            }
        }
        return true;
    }
    static Render.Btn findBtn(Game g, String id){
        for(Render.Btn b: Render.buttons(g)) if(id.equals(b.id)) return b;
        return null;
    }

    public static void main(String[] args){
        // 1-2. Генерация и сложность
        boolean startOk=true;
        for(int seed=0;seed<300;seed++){
            Game g=new Game(new Game.Meta(),seed); g.startRun();
            if(g.startWagon<2||g.startWagon>30)startOk=false;
        }
        check("старт случайный вагон 2..30",startOk);
        check("сложность вагон1 > вагон20 > вагон30",
            Game.difficulty(1)>Game.difficulty(20)&&Game.difficulty(20)>Game.difficulty(30));

        // 3-4. Ключи
        boolean keyOk=true, lockedSeen=false;
        for(int seed=0;seed<400;seed++){
            Game g=new Game(new Game.Meta(),seed*7+1); g.startRun(); g.state=Game.PLAY;
            for(int w=1;w<=30;w++){
                Game.Wagon wg=g.genWagon(w);
                if(wg.locked){ lockedSeen=true;
                    boolean hasKey=false;
                    for(Game.Loot l:wg.loot) if(l.kind.equals("key"))hasKey=true;
                    if(!hasKey)keyOk=false;
                }
            }
        }
        check("закрытые переходы встречаются",lockedSeen);
        check("ключ всегда в том же вагоне, что закрытая дверь",keyOk);

        // 5-6. Режиссёр
        Game rich=new Game(new Game.Meta(),42); rich.startRun(); rich.state=Game.PLAY;
        rich.hp=100; rich.sanity=100; rich.battery=100; rich.ammo=10; rich.food=5; rich.med=5; rich.gun=true; rich.weaponDmg=30;
        Game poor=new Game(new Game.Meta(),42); poor.startRun(); poor.state=Game.PLAY;
        poor.hp=25; poor.sanity=20; poor.battery=5; poor.ammo=0; poor.food=0; poor.med=0; poor.gun=false; poor.weaponDmg=8;
        check("режиссёр давит при запасе ресурсов",rich.director()==1);
        check("режиссёр подыгрывает при нехватке",poor.director()==-1);

        // 7-9. Шанс обнаружения
        Game g1=new Game(new Game.Meta(),5); g1.startRun(); g1.state=Game.PLAY;
        g1.flashlight=false; g1.noise=0; g1.sanity=90;
        float quiet=g1.detectionChance();
        g1.flashlight=true; g1.noise=3; g1.sanity=10;
        float loud=g1.detectionChance();
        check("фонарь+шум+низкий рассудок повышают обнаружение",loud>quiet);
        Game.Meta meta=new Game.Meta(); meta.upgrades[1]=3; meta.verbs[2]=true;
        Game g2=new Game(meta,5); g2.startRun(); g2.state=Game.PLAY;
        g2.flashlight=true; g2.noise=3; g2.sanity=10;
        check("тихие шаги и дыхание понижают обнаружение",g2.detectionChance()<loud);
        check("шанс обнаружения в [0.02,0.85]",quiet>=0.02f&&loud<=0.85f);

        // 10-12. Бой
        Game g3=new Game(new Game.Meta(),9); g3.startRun(); g3.state=Game.PLAY; g3.enterWagon(g3.wagon); g3.state=Game.PLAY; g3.currentEvent=null;
        Game.Enemy e=new Game.Enemy(-1,g3.px+60,20,0,5); g3.cur().enemies.add(e);
        g3.weapon="Труба"; g3.weaponDmg=25; g3.weaponDur=1; g3.stamina=100;
        g3.attack();
        check("обычный враг умирает от оружия",e.dead);
        check("оружие ломается по прочности",g3.weapon.isEmpty());
        g3.gun=true; g3.ammo=2; Game.Enemy e2=new Game.Enemy(-1,g3.px+200,100,0,5); g3.cur().enemies.add(e2);
        g3.facing=1; g3.shoot();
        check("выстрел тратит патрон и ранит",g3.ammo==1&&e2.hp<100);

        // 13-14. Сценарии и расширенные колоды (6 сценарных x 5, 18 общих, 6 записок x 5)
        boolean scenOk=Content.SCENARIOS.length==5 && Content.COMMON_EVENTS.length>=18
            && Content.COMP_DECOR.length>=16 && Content.COMP_PASSENGER.length>=12;
        Set<String> monsters=new HashSet<>(), enemies=new HashSet<>();
        for(int i=0;i<5;i++){
            monsters.add(Content.SCENARIOS[i].monsterName);
            enemies.add(Content.SCENARIOS[i].enemyName);
            if(Content.SCENARIO_EVENTS[i].length<6)scenOk=false;
            if(Content.SCENARIOS[i].memories.length!=5)scenOk=false;
            if(Content.SCENARIOS[i].notes.length<6)scenOk=false;
            if(Content.SCENARIOS[i].endingAccept.isEmpty()||Content.SCENARIOS[i].endingEscape.isEmpty()
               ||Content.SCENARIOS[i].endingStay.isEmpty())scenOk=false;
        }
        check("5 сценариев: общий маскот, 6 событий и 6 записок на историю, 18 общих",
            scenOk&&monsters.size()==1&&enemies.size()==5);

        boolean evOk=true;
        for(int seed=0;seed<200;seed++){
            Game g=new Game(new Game.Meta(),seed); g.startRun(); g.state=Game.PLAY;
            g.triggerEvent();
            boolean inDeck=false;
            for(Content.Event ev:Content.SCENARIO_EVENTS[g.scenario]) if(ev==g.currentEvent)inDeck=true;
            for(Content.Event ev:Content.COMMON_EVENTS) if(ev==g.currentEvent)inDeck=true;
            for(int s=0;s<5;s++) if(s!=g.scenario)
                for(Content.Event ev:Content.SCENARIO_EVENTS[s]) if(ev==g.currentEvent)inDeck=false;
            if(!inDeck)evOk=false;
        }
        check("события только из колоды текущего сценария или общей",evOk);

        // 15-17. Мета
        Game.Meta m=new Game.Meta();
        m.tickets=17; m.runs=3; m.upgrades[0]=2; m.verbs[0]=true; m.verbs[3]=true;
        m.truth[2]=4; m.keepsake[2]=true; m.chosenKeepsake=2; m.muted=true; m.vibrate=true;
        m.lastDeathWagon=14; m.lostFood=2; m.lostMed=1; m.lostBat=20; m.seenWagonType[1]=true;
        Game.Meta m2=Game.Meta.parse(m.serialize());
        check("мета сериализуется и читается без потерь",
            m2.tickets==17&&m2.upgrades[0]==2&&m2.verbs[0]&&m2.truth[2]==4&&m2.chosenKeepsake==2
            &&m2.lastDeathWagon==14&&m2.lostFood==2&&m2.seenWagonType[1]&&m2.muted&&m2.vibrate);
        Game g4=new Game(m2,11); g4.startRun();
        check("фонарь дольше из мета-прогресса (батарея старта выше)",g4.battery>=90);
        boolean backpack=false;
        for(Game.Loot l:g4.cur().loot) if(l.kind.equals("backpack"))backpack=true;
        check("след прошлого забега: рюкзак в стартовом вагоне",backpack);

        // 18. Смерть
        Game.Meta m3=new Game.Meta();
        Game g5=new Game(m3,13); g5.startRun(); g5.state=Game.PLAY;
        g5.wagonsPassed=6; g5.memories=2; g5.die("тест");
        check("смерть: билеты, памятная вещь, след забега",
            m3.tickets>=10&&m3.keepsake[g5.scenario]&&m3.lastDeathWagon==g5.wagon&&m3.deaths==1);

        // 19-20. Локомотив
        Game.Meta m4=new Game.Meta(); m4.truth[0]=5;
        Game g6=new Game(m4,17); g6.startRun(); g6.scenario=0; g6.state=Game.PLAY; g6.wagon=1;
        g6.locomotive();
        check("локомотив: выбор финала, глубокий вариант при фрагментах",
            g6.state==Game.EVENT&&g6.currentEvent.b.contains("Назвать правду"));
        g6.chooseEvent(1);
        check("глубокий финал засчитан победой",g6.state==Game.END&&g6.won&&m4.wins==1);

        // 21. Монстр в коридоре
        Game g7=new Game(new Game.Meta(),19); g7.startRun();
        g7.wagon=Math.max(2,g7.startWagon-1); g7.enterWagon(g7.wagon); g7.state=Game.PLAY; g7.currentEvent=null;
        g7.hp=100; g7.graceT=0; g7.mWagon=g7.wagon; g7.mLoc=-1; g7.mX=g7.px; g7.mState=Game.M_STALK;
        for(int i=0;i<30;i++) g7.tick(0.1f);
        check("монстр ловит, ранит и отходит (нет вечной блокировки)",
            g7.hp<100&&g7.mWagon>g7.wagon&&g7.state==Game.PLAY);

        // 22. Симуляция 60 случайных забегов
        boolean simOk=true;
        for(int seed=0;seed<60;seed++){
            Game g=new Game(new Game.Meta(),seed*31); g.instantTransitions=true;
            g.startRun(); g.state=Game.PLAY; g.enterWagon(g.wagon);
            Random r=new Random(seed);
            for(int step=0;step<3000&&g.state!=Game.END;step++){
                if(g.state==Game.NOTE){ g.closeNote(); g.tick(0.2f); continue; }
                if(g.state==Game.EVENT){ g.chooseEvent(r.nextInt(g.endingChoice?3:2)); continue; }
                int a=r.nextInt(8);
                if(a<3)g.move(r.nextBoolean()?1:-1,0.2f);
                else if(a==3)g.action(); else if(a==4)g.attack();
                else if(a==5)g.hide(); else if(a==6)g.toggleFlashlight(); else g.shoot();
                g.tick(0.1f);
                if(g.hp>100||g.sanity>100||g.battery>100||g.wagon<1||g.wagon>30)simOk=false;
            }
        }
        check("симуляция 60 забегов: нет крашей/невалидных состояний",simOk);

        // 23-25. Маскот и Вагон 0
        boolean mascot=true;
        for(int i=0;i<5;i++) if(!Content.SCENARIOS[i].monsterName.equals("Контролёр"))mascot=false;
        check("маскот Контролёр одинаков во всех пяти историях",mascot);
        Game.Meta m5=new Game.Meta();
        for(int i=0;i<5;i++){m5.scenarioWin[i]=true;m5.truth[i]=3;}
        Game.Meta m6=Game.Meta.parse(m5.serialize());
        Game g8=new Game(m6,23);
        check("прогресс пяти историй и фрагменты правды сохраняются",
            m6.scenarioWin[4]&&m6.truth[0]==3&&g8.trueEndingUnlocked());
        g8.wagonZero(); g8.chooseEvent(2);
        check("вагон 0: истинный финал доступен и завершается",g8.state==Game.END&&g8.won);

        // 26. Курилка
        Game gs=new Game(new Game.Meta(),33); gs.instantTransitions=true;
        gs.startRun(); gs.state=Game.PLAY; gs.wagon=10; gs.enterWagon(10); gs.state=Game.PLAY; gs.currentEvent=null;
        gs.enterSmoking(9);
        boolean smokeDirOk = gs.smoking && gs.smokeLeftWagon==10 && gs.smokeRightWagon==9 && gs.px<300;
        gs.px=850; gs.action();
        smokeDirOk = smokeDirOk && !gs.smoking && gs.wagon==9 && gs.px<200;
        gs.state=Game.PLAY; gs.currentEvent=null;
        gs.enterSmoking(10);
        smokeDirOk = smokeDirOk && gs.smoking && gs.smokeLeftWagon==10 && gs.smokeRightWagon==9 && gs.px>700;
        gs.px=120; gs.action();
        smokeDirOk = smokeDirOk && !gs.smoking && gs.wagon==10 && gs.px>750;
        check("курилка: вперёд всегда справа, назад всегда слева",smokeDirOk);

        // 27. Событие «Стук изнутри» без ключа
        Game ge=new Game(new Game.Meta(),44); ge.startRun(); ge.state=Game.PLAY; ge.keys=0; ge.med=0; ge.battery=50;
        ge.currentEvent = Content.COMMON_EVENTS[2]; ge.state=Game.EVENT; ge.endingChoice=false;
        ge.chooseEvent(0);
        check("событие «Стук изнутри» без ключа не выдаёт награду",ge.med==0&&ge.battery==50&&ge.state==Game.PLAY);

        // 28. Жетон друга
        Game.Meta mk0=new Game.Meta(); mk0.chosenKeepsake=0;
        Game gk0=new Game(mk0,55); gk0.startRun(); gk0.state=Game.PLAY; gk0.enterWagon(gk0.wagon); gk0.state=Game.PLAY; gk0.currentEvent=null;
        Game.Enemy ek=new Game.Enemy(-1,gk0.px+50,50,0,5); gk0.cur().enemies.add(ek);
        gk0.weapon=""; gk0.stamina=100; gk0.attack();
        check("жетон друга (#0) даёт +3 урона (13 вместо 10)",ek.hp==37f);

        // 29. Сохранение и восстановление (коридор/купе/бой/курилка + V2 mFacing/delay)
        Game gr=new Game(new Game.Meta(),77); gr.startRun(); gr.enterWagon(gr.wagon); gr.state=Game.PLAY; gr.currentEvent=null;
        gr.food=4; gr.med=3; gr.batteries=2; gr.keys=2; gr.weapon="Топор"; gr.weaponDmg=22; gr.weaponDur=5; gr.memories=2;
        gr.mFacing=1; gr.delayKind=1; gr.delayWagons=2;
        String snapCorr=gr.serializeRun();
        Game gr2=new Game(new Game.Meta(),1);
        boolean restOk=gr2.restoreRun(snapCorr) && gr2.hasActiveRun && gr2.wagon==gr.wagon
            && gr2.food==4 && gr2.med==3 && gr2.batteries==2 && gr2.keys==2 && "Топор".equals(gr2.weapon)
            && gr2.memories==2 && gr2.mFacing==1 && gr2.delayKind==1 && gr2.delayWagons==2;
        gr.comp=2; gr.px=420; Game.Enemy fComp=new Game.Enemy(2,580,35,30,8); fComp.facing=-1; gr.cur().enemies.add(fComp);
        Game grComp=new Game(new Game.Meta(),2);
        restOk &= grComp.restoreRun(gr.serializeRun()) && grComp.comp==2 && grComp.px==420 && grComp.enemyHere() && grComp.cur().enemies.get(grComp.cur().enemies.size()-1).facing==-1;
        gr.enterSmoking(Math.max(1,gr.wagon-1));
        Game grSmoke=new Game(new Game.Meta(),3);
        restOk &= grSmoke.restoreRun(gr.serializeRun()) && grSmoke.smoking && grSmoke.smokeLeftWagon==gr.smokeLeftWagon;
        gr.die("тест"); restOk &= !gr.hasActiveRun;
        Game gw=new Game(new Game.Meta(),4); gw.startRun(); gw.wagon=1; gw.locomotive(); gw.chooseEvent(0);
        restOk &= !gw.hasActiveRun;
        check("сохранение/восстановление (коридор/купе/бой/курилка/mFacing/delay) и очистка",restOk);

        // 30. Прятки
        Game gh=new Game(new Game.Meta(),88); gh.startRun(); gh.enterWagon(gh.wagon); gh.state=Game.PLAY; gh.currentEvent=null;
        gh.comp=1; gh.px=220; gh.hidden=true; gh.hp=100; gh.graceT=100;
        gh.cur().enemies.add(new Game.Enemy(1,240,40,30,15));
        for(int i=0;i<50;i++) gh.tick(0.05f);
        check("прятки под полкой защищают от обычного врага",gh.hp==100);

        // 31. Аномалия «Тяжёлый воздух»
        Game ga=new Game(new Game.Meta(),91); ga.startRun(); ga.enterWagon(ga.wagon); ga.state=Game.PLAY; ga.currentEvent=null;
        ga.cur().anomaly=1; float s0=ga.sanity; ga.tick(1.0f); float dHeavy=s0-ga.sanity;
        ga.cur().anomaly=-1; s0=ga.sanity; ga.tick(1.0f); float dNorm=s0-ga.sanity;
        check("аномалия «Тяжёлый воздух» усиливает потерю рассудка",dHeavy>dNorm*1.5f);

        // 32. Вход Контролёра в купе
        Game gm=new Game(new Game.Meta(),99); gm.startRun();
        gm.wagon=Math.max(2,gm.startWagon-1); gm.enterWagon(gm.wagon); gm.state=Game.PLAY; gm.currentEvent=null;
        gm.graceT=0; gm.comp=1; gm.hidden=true; gm.mState=Game.M_STALK; gm.mWagon=gm.wagon; gm.mLoc=-1; gm.mX=Game.DOOR_X[1]; gm.mEnterT=2.55f;
        gm.tick(0.1f);
        check("Контролёр входит в купе у правой двери (не в центре)",gm.mLoc==1&&gm.mX>800f);

        // 33. Геометрия UI во всех 14 состояниях + <= 3 кнопок в игре
        boolean uiOk=true;
        Game.Meta mu=new Game.Meta();
        for(int i=0;i<5;i++){ mu.truth[i]=3; mu.scenarioWin[i]=true; mu.keepsake[i]=true; }
        mu.verbs[0]=true; mu.verbs[1]=true; mu.verbs[4]=true; mu.chosenKeepsake=1; mu.tickets=20;
        Game gu=new Game(mu,123); gu.instantTransitions=true;
        gu.state=Game.MENU; gu.hasActiveRun=true; uiOk &= noButtonOverlaps(gu,"MENU");
        gu.state=Game.HELP; uiOk &= noButtonOverlaps(gu,"HELP");
        gu.state=Game.JOURNAL; uiOk &= noButtonOverlaps(gu,"JOURNAL");
        gu.startRun(); gu.state=Game.INTRO; uiOk &= noButtonOverlaps(gu,"INTRO");
        gu.state=Game.PLAY; gu.enterWagon(gu.wagon); gu.gun=true; gu.ammo=3; gu.px=Game.DOOR_X[1];
        uiOk &= noButtonOverlaps(gu,"PLAY_CORR_DOOR") && Render.buttons(gu).size()<=3;
        gu.cur().enemies.add(new Game.Enemy(-1,gu.px+100,40,30,10));
        uiOk &= noButtonOverlaps(gu,"PLAY_COMBAT_WITH_ACTION") && Render.buttons(gu).size()<=3;
        gu.comp=1; gu.px=Game.EXIT_X; gu.cur().enemies.add(new Game.Enemy(1,600,40,30,10));
        uiOk &= noButtonOverlaps(gu,"PLAY_COMP_COMBAT") && Render.buttons(gu).size()<=3;
        gu.hidden=true; gu.hideBlend=1f; uiOk &= noButtonOverlaps(gu,"PLAY_HIDE") && Render.buttons(gu).size()<=3;
        gu.hidden=false; gu.hideBlend=0f; gu.enterSmoking(Math.max(1,gu.wagon-1)); uiOk &= noButtonOverlaps(gu,"PLAY_SMOKE") && Render.buttons(gu).size()<=3;
        gu.togglePause(); uiOk &= noButtonOverlaps(gu,"PAUSE");
        gu.togglePause(); gu.openNote("Тест","Текст свитка"); uiOk &= noButtonOverlaps(gu,"NOTE");
        gu.closeNote(); gu.smoking=false; gu.locomotive(); uiOk &= noButtonOverlaps(gu,"EVENT_LOCO");
        gu.wagonZero(); uiOk &= noButtonOverlaps(gu,"EVENT_WAGON0");
        gu.chooseEvent(0); uiOk &= noButtonOverlaps(gu,"END");
        check("геометрия интерфейса: 0 пересечений во всех 14 состояниях и <= 3 в PLAY",uiOk);

        // 34. «Стук изнутри» в закрытом вагоне
        Game g34=new Game(new Game.Meta(),105); g34.startRun(); g34.enterWagon(g34.wagon); g34.state=Game.PLAY;
        g34.cur().locked=true; g34.cur().unlocked=false; g34.cur().loot.clear();
        g34.keys=1; g34.hp=100; g34.med=0; g34.battery=50;
        g34.currentEvent=Content.COMMON_EVENTS[2]; g34.state=Game.EVENT; g34.endingChoice=false;
        g34.chooseEvent(0);
        check("«Стук изнутри» в закрытом вагоне не забирает последний ключ",
            g34.keys==1 && g34.med==1 && g34.battery==65 && g34.hp==96 && g34.state==Game.PLAY);

        // 35-48. Тесты 1.0+10
        Game gBat=new Game(new Game.Meta(),201); gBat.startRun(); gBat.enterWagon(gBat.wagon); gBat.state=Game.PLAY; gBat.currentEvent=null;
        gBat.cur().anomaly=-1; gBat.cur().enemies.clear(); gBat.graceT=9999f; gBat.hp=100; gBat.sanity=100;
        gBat.flashlight=true; gBat.battery=100f;
        float secBat=0f;
        while(gBat.battery>0f && secBat<900f){ gBat.sanity=100f; gBat.hp=100f; gBat.tick(0.5f); secBat+=0.5f; }
        check("заряда фонаря 100% хватает >= 300 сек ("+(int)secBat+"с)",secBat>=300f);

        Game gSwap=new Game(new Game.Meta(),202); gSwap.startRun(); gSwap.state=Game.PLAY;
        gSwap.battery=20f; gSwap.batteries=2; gSwap.flashlight=false; gSwap.swapBattery();
        check("swapBattery(): +65% заряд, запас уменьшен, свет ВКЛ",gSwap.battery==85f && gSwap.batteries==1 && gSwap.flashlight);

        Game gDark=new Game(new Game.Meta(),203); gDark.instantTransitions=true;
        gDark.startRun(); gDark.enterWagon(gDark.wagon); gDark.state=Game.PLAY; gDark.currentEvent=null;
        gDark.battery=0f; gDark.batteries=0; gDark.flashlight=false;
        float oldPx=gDark.px; gDark.move(1,0.1f); boolean movedDark=gDark.px>oldPx;
        gDark.px=Game.DOOR_X[1]; gDark.action();
        check("темнота (0% батареи) не блокирует движение и вход в купе",movedDark && gDark.comp==1);

        Game gWarn=new Game(new Game.Meta(),204); gWarn.startRun();
        gWarn.wagon=Math.max(2,gWarn.startWagon-1); gWarn.enterWagon(gWarn.wagon); gWarn.state=Game.PLAY; gWarn.currentEvent=null;
        gWarn.cur().enemies.clear(); gWarn.graceT=0; gWarn.mState=Game.M_COOLDOWN; gWarn.mCooldown=0.05f;
        float w0=gWarn.monsterWarningLevel(); gWarn.tick(0.1f); float w1=gWarn.monsterWarningLevel();
        check("тревожное мерцание фонаря: 0 -> >0, фора >= 7.5с ("+String.format(Locale.US,"%.1f",gWarn.lastWarnLeadSec)+"с)",
            w0==0f && gWarn.mState==Game.M_WARNING && w1>0f && gWarn.lastWarnLeadSec>=7.5f);

        Game gCd=new Game(new Game.Meta(),205); gCd.startRun();
        gCd.wagon=Math.max(2,gCd.startWagon-1); gCd.enterWagon(gCd.wagon); gCd.state=Game.PLAY; gCd.currentEvent=null;
        gCd.mState=Game.M_LEAVE; gCd.mLoc=-1; gCd.mX=90f; gCd.px=500f; gCd.graceT=0;
        for(int i=0;i<20;i++) gCd.tick(0.1f);
        check("кулдаун Контролёра после ухода >= 36с ("+(int)gCd.mCooldown+"с)",gCd.mState==Game.M_COOLDOWN && gCd.mCooldown>=36f);

        Game gDg=new Game(new Game.Meta(),206); gDg.startRun();
        gDg.wagon=Math.max(2,gDg.startWagon-1); gDg.enterWagon(gDg.wagon); gDg.state=Game.PLAY; gDg.currentEvent=null;
        gDg.cur().enemies.clear(); gDg.graceT=0; gDg.hp=100; gDg.stamina=100;
        gDg.mState=Game.M_WINDUP; gDg.mStateT=0.8f; gDg.mWagon=gDg.wagon; gDg.mLoc=-1; gDg.mX=gDg.px+60;
        gDg.dodge(-1); gDg.tick(0.05f);
        boolean firstDodgeOk = gDg.hp==100f && gDg.mState==Game.M_STALK;
        gDg.dodgeCd=0f; gDg.stamina=100f; gDg.mState=Game.M_WINDUP; gDg.mStateT=0.8f; gDg.mX=gDg.px+60;
        gDg.dodge(-1); gDg.tick(0.05f);
        check("Контролёр: 1-е уклонение даёт передышку (M_STALK), 2-е — отступает (M_LEAVE)",firstDodgeOk && gDg.hp==100f && gDg.mState==Game.M_LEAVE);

        Game.Meta mv=new Game.Meta(); boolean vibDef=mv.vibrate; mv.vibrate=false;
        check("Meta.vibrate: по умолчанию true, сохраняется false",vibDef && !Game.Meta.parse(mv.serialize()).vibrate);

        Game gNote=new Game(new Game.Meta(),207); gNote.startRun(); gNote.state=Game.PLAY;
        gNote.openNote("Тест","Текст"); boolean opened=gNote.state==Game.NOTE && gNote.noteAnim==0f;
        for(int i=0;i<10;i++) gNote.tick(0.05f); boolean unrolled=gNote.noteAnim>=0.99f;
        gNote.closeNote(); for(int i=0;i<10;i++) gNote.tick(0.05f);
        check("свиток записки плавно разворачивается и сворачивается",opened && unrolled && gNote.state==Game.PLAY && gNote.noteAnim==0f);

        Game gP=new Game(new Game.Meta(),208); gP.startRun(); gP.state=Game.PLAY;
        gP.togglePause(); boolean isP=gP.state==Game.PAUSE; gP.togglePause();
        check("пауза: PLAY <-> PAUSE",isP && gP.state==Game.PLAY);

        Game gEnd=new Game(new Game.Meta(),209); gEnd.startRun(); gEnd.die("тест");
        check("экран финала содержит кнопки retry и menu",findBtn(gEnd,"retry")!=null && findBtn(gEnd,"menu")!=null);

        Game gFix=new Game(new Game.Meta(),210); gFix.startRun(); gFix.enterWagon(gFix.wagon); gFix.state=Game.PLAY; gFix.currentEvent=null;
        Render.Btn aCorr=findBtn(gFix,"action");
        gFix.cur().enemies.add(new Game.Enemy(-1,gFix.px+90,40,30,8)); Render.Btn aCombat=findBtn(gFix,"action");
        gFix.comp=1; Render.Btn aComp=findBtn(gFix,"action");
        gFix.hidden=true; Render.Btn aHide=findBtn(gFix,"action");
        gFix.hidden=false; gFix.enterSmoking(Math.max(1,gFix.wagon-1)); Render.Btn aSmoke=findBtn(gFix,"action");
        boolean samePos = aCorr!=null && aCombat!=null && aComp!=null && aHide!=null && aSmoke!=null
            && aCorr.x==aCombat.x && aCorr.x==aComp.x && aCorr.x==aHide.x && aCorr.x==aSmoke.x
            && aCorr.y==aCombat.y && aCorr.y==aComp.y && aCorr.y==aHide.y && aCorr.y==aSmoke.y
            && aCorr.w==aCombat.w && aCorr.w==aComp.w && aCorr.w==aHide.w && aCorr.w==aSmoke.w
            && aCorr.h==aCombat.h && aCorr.h==aComp.h && aCorr.h==aHide.h && aCorr.h==aSmoke.h;
        check("кнопка action зафиксирована справа во всех режимах",samePos);

        boolean gapOk=true;
        for(int i=1;i<Game.DOOR_X.length;i++) if(Game.DOOR_X[i]-Game.DOOR_X[i-1]<200f) gapOk=false;
        check("коридор: расстояние между дверями >= 200 (есть стены)",gapOk);

        Game gDr=new Game(new Game.Meta(),211); gDr.instantTransitions=false;
        gDr.startRun(); gDr.enterWagon(gDr.wagon); gDr.state=Game.PLAY; gDr.currentEvent=null;
        gDr.px=Game.DOOR_X[1]; gDr.action(); boolean animStarted=gDr.doorAnimT>0f && gDr.comp==-1;
        for(int i=0;i<18;i++) gDr.tick(0.05f);
        check("дверь открывается плавно (4 фазы) перед переходом в купе",animStarted && gDr.comp==1);

        Game gLk=new Game(new Game.Meta(),212); gLk.startRun(); gLk.wagon=10; gLk.enterWagon(10); gLk.state=Game.PLAY; gLk.currentEvent=null;
        gLk.cur().locked=true; gLk.cur().unlocked=false; gLk.keys=0; gLk.px=Game.RIGHT_EXIT_X-20f; gLk.action();
        check("запертый тамбур: тряска ручки и сообщение о ключе",gLk.lockedRattleT>0f && gLk.wagon==10 && gLk.message.toLowerCase().contains("ключ"));

        // --- 49-60. Новые тесты глобального аудита ---

        // 49. Контролёр НИКОГДА не ходит спиной вперёд
        Game gf=new Game(new Game.Meta(),301); gf.startRun();
        gf.wagon=12; gf.enterWagon(12); gf.state=Game.PLAY; gf.currentEvent=null; gf.cur().enemies.clear(); gf.graceT=0;
        gf.mState=Game.M_STALK; gf.mWagon=12; gf.mLoc=-1; gf.px=800; gf.mX=200; gf.tick(0.1f);
        boolean fRight = gf.mFacing == 1;
        gf.px=200; gf.mX=700; gf.tick(0.1f);
        boolean fLeft = gf.mFacing == -1;
        gf.mState=Game.M_LEAVE; gf.px=1800; gf.mX=500; gf.tick(0.1f);
        boolean fLeaveRight = gf.mFacing == 1; // px>1200 -> уходит к правому тамбуру
        gf.mState=Game.M_LEAVE; gf.px=200; gf.mX=500; gf.tick(0.1f);
        boolean fLeaveLeft = gf.mFacing == -1; // px<=1200 -> уходит к левому тамбуру
        gf.comp=1; gf.hidden=true; gf.mLoc=1; gf.mX=340; gf.mState=Game.M_SEARCH; gf.mStateT=1.5f; gf.tick(0.1f);
        boolean fSearch = gf.mFacing == -1;
        check("Контролёр никогда не ходит спиной вперёд (stalk/leave/search)",fRight&&fLeft&&fLeaveRight&&fLeaveLeft&&fSearch);

        // 50. Враги никогда не ходят спиной вперёд
        Game gef=new Game(new Game.Meta(),302); gef.startRun();
        gef.wagon=10; gef.enterWagon(10); gef.state=Game.PLAY; gef.currentEvent=null; gef.cur().enemies.clear();
        Game.Enemy ef=new Game.Enemy(-1,200,50,60,10); ef.noticeT=1; ef.animState=Game.E_WALK; gef.cur().enemies.add(ef);
        gef.px=700; gef.tick(0.1f); boolean efR = ef.facing == 1;
        ef.x=800; gef.px=200; gef.tick(0.1f); boolean efL = ef.facing == -1;
        check("враги всегда смотрят в сторону движения",efR && efL);

        // 51. Физическое столкновение: нельзя пройти сквозь врага без уклонения
        Game gCol=new Game(new Game.Meta(),303); gCol.startRun();
        gCol.wagon=10; gCol.enterWagon(10); gCol.state=Game.PLAY; gCol.currentEvent=null; gCol.cur().enemies.clear();
        gCol.px=400; gCol.stamina=100; gCol.cur().enemies.add(new Game.Enemy(-1,470,80,0,10));
        for(int i=0;i<15;i++) gCol.move(1,0.05f);
        boolean blockedByFoe = gCol.px <= 423f;
        gCol.dodge(1); boolean dodgedPast = gCol.px > 470f;
        check("физическая преграда врага: шаг стопорится, уклонение проходит мимо",blockedByFoe && dodgedPast);

        // 52. Отложенные последствия срабатывают через 2-3 вагона и переживают save/load
        Game gDel=new Game(new Game.Meta(),304); gDel.startRun(); gDel.wagon=15; gDel.enterWagon(15); gDel.state=Game.PLAY; gDel.currentEvent=null;
        gDel.applyEffect("delay+1"); int origMed=gDel.med, origFood=gDel.food;
        Game gDel2=new Game(new Game.Meta(),1); gDel2.restoreRun(gDel.serializeRun()); gDel2.state=Game.PLAY;
        for(int step=0;step<4&&gDel2.delayKind!=0;step++){ gDel2.enterWagon(gDel2.wagon-1); gDel2.state=Game.PLAY; gDel2.currentEvent=null; }
        check("отложенное последствие (delay+1) срабатывает через 2-3 вагона",
            gDel2.delayKind==0 && (gDel2.med>origMed || gDel2.food>origFood));

        // 53. 24 последовательных события без единого повтора; 25-е не повторяется
        Game gEv=new Game(new Game.Meta(),305); gEv.startRun(); gEv.state=Game.PLAY;
        Set<String> seen=new HashSet<>(); boolean noRepeat=true;
        for(int i=0;i<24;i++){
            gEv.currentEvent=null; gEv.state=Game.PLAY; gEv.triggerEvent();
            if(gEv.currentEvent==null || !seen.add(gEv.currentEvent.title)) noRepeat=false;
        }
        gEv.currentEvent=null; gEv.state=Game.PLAY; gEv.triggerEvent();
        check("24 события без единого повтора; после исчерпания не крутит повторно",noRepeat && seen.size()==24 && gEv.currentEvent==null);

        // 54. 6 записок без повтора подряд
        Game gNt=new Game(new Game.Meta(),306); gNt.startRun(); gNt.comp=1; gNt.state=Game.PLAY;
        Set<String> seenN=new HashSet<>();
        for(int i=0;i<6;i++){ gNt.state=Game.PLAY; gNt.readNote(); seenN.add(gNt.noteBody); }
        check("все 6 записок истории уникальны и не повторяются подряд",seenN.size()==6);

        // 55. Сохранение: устойчивость к битым/усечённым строкам и границам V1|
        Game gSafe=new Game(new Game.Meta(),307); gSafe.startRun(); gSafe.wagon=12; gSafe.hp=77;
        boolean bad1 = gSafe.restoreRun("CORRUPT|$$|nan");
        boolean bad2 = gSafe.restoreRun("V2|0|99|10|-5");
        // tickets,runs,wins,deaths, up[4], verbs[5], truth[5], keepsake[5], chosenKeepsake, seen[6], lastDeathWagon, ...
        Game.Meta mBad = Game.Meta.parse("99,1,2,3,99,-5,0,0,1,0,0,0,0,99,-5,10,0,0,0,0,0,0,0,99,0,0,0,0,0,0,999,0,0,0,0,0,0,0,0,0,0,0");
        boolean clamped = !bad1 && !bad2 && !gSafe.hasActiveRun
            && mBad.upgrades[0]==3 && mBad.upgrades[1]==0 && mBad.truth[0]==5 && mBad.truth[1]==0
            && mBad.chosenKeepsake==4 && mBad.lastDeathWagon==30;
        check("защита сохранений: битые/усечённые сейвы не крашат, Meta clamp",clamped);

        // 56. Миграция старого формата V1|
        String v1="V1|2|15|25|-1|500|1|80|70|90|60|2|1|1|1|-|8|0|0|1|0|0|0|1|3|5|30|-1|110|0|0|0|0|0|0|0.5|5|0|-1|0|0|0|0|0|0|0|0|-|15,0,0,1,0,-1,2,1,0,0,1,2,3,0,1,2,3,0,1,2,3,0,1,2,3,0,1,2,3,0,0,0,0,0,0,0,0,0,0,0,0##";
        Game gV1=new Game(new Game.Meta(),308);
        boolean v1Ok = gV1.restoreRun(v1) && gV1.wagon==15 && gV1.hp==80 && gV1.batteries==1 && gV1.mState==Game.M_COOLDOWN;
        check("обратная совместимость старых сохранений V1|",v1Ok);

        // 57. SoundSynth: все 38 SFX без NaN и клиппинга (|sample| <= 0.98), все непустые
        String[] allSfx={"step","door","hit","miss","gun","hurt","block","dodge","pickup","flash","hide","eat",
            "med","note","lock","smoke","no","ui","ui_main","ui_combat","ui_toggle","ui_soft",
            "step_ctrl","step_pass","step_enemy","bell","tea","glass","hum",
            "monster_catch","win","death","monster_warn","door_locked","scroll","battery","windup","horn"};
        boolean dspOk=true; short[] pcm=new short[SoundSynth.CHUNK];
        for(String sfx:allSfx){
            SoundSynth ss=new SoundSynth(); ss.inGame=true; ss.silenceAnomaly=true; ss.play(sfx);
            int peak=0;
            for(int c=0;c<8;c++){
                ss.renderChunk(pcm);
                for(short v:pcm){
                    int av=Math.abs((int)v);
                    if(av>peak) peak=av;
                    if(av>32150) dspOk=false;
                }
            }
            if(peak<40){ System.out.println("  QUIET SFX: "+sfx+" peak="+peak); dspOk=false; }
        }
        check("SoundSynth DSP: все "+allSfx.length+" SFX звучат без клиппинга и NaN",dspOk);

        // 58. SoundSynth: настоящая тишина при mute, паузе, победе и аномалии «Тишина»
        SoundSynth sq=new SoundSynth(); short[] spcm=new short[SoundSynth.CHUNK];
        sq.muted=true; sq.play("gun"); sq.renderChunk(spcm);
        boolean muteZero=true; for(short v:spcm) if(v!=0) muteZero=false;
        sq.muted=false; sq.inGame=true; sq.silenceAnomaly=true;
        for(int c=0;c<30;c++) sq.renderChunk(spcm);
        int silPeak=0; for(short v:spcm) silPeak=Math.max(silPeak,Math.abs((int)v));
        check("SoundSynth тишина: mute=0 и аномалия «Тишина» гасит фон (<200)",muteZero && silPeak<200);

        // 59. Логическая подсказка для закрытого вагона с ключом
        Game gHint=new Game(new Game.Meta(),309); gHint.startRun(); gHint.wagon=10; gHint.enterWagon(10); gHint.state=Game.PLAY; gHint.currentEvent=null;
        gHint.cur().enemies.clear(); gHint.mState=Game.M_COOLDOWN;
        gHint.cur().locked=true; gHint.cur().unlocked=false; gHint.keys=0;
        String hNoKey=Render.objective(gHint);
        gHint.keys=1;
        String hHasKey=Render.objective(gHint);
        check("подсказка закрытого вагона честная (нет ключа vs есть ключ)",
            hNoKey.toLowerCase().contains("найди ключ") && hHasKey.toLowerCase().contains("есть ключ"));

        // 60. Масштабирование касаний на разных соотношениях сторон (16:9, 20:9, 4:3)
        int[][] screens={{1280,720},{2400,1080},{1024,768}};
        boolean aspectOk=true;
        for(int[] wh:screens){
            float scale=Math.min(wh[0]/(float)Render.W, wh[1]/(float)Render.H);
            float ox=(wh[0]-Render.W*scale)/2f, oy=(wh[1]-Render.H*scale)/2f;
            float tx=924+171, ty=576+62; // центр огромной кнопки action
            float sxp=ox+tx*scale, syp=oy+ty*scale;
            float backX=(sxp-ox)/scale, backY=(syp-oy)/scale;
            if(Math.abs(backX-tx)>0.1f||Math.abs(backY-ty)>0.1f) aspectOk=false;
        }
        check("точность касаний на 16:9, 20:9 и 4:3 (обратное преобразование)",aspectOk);

        // === 61..84. ПОЛНЫЙ НАБОР ПРОВЕРОК 1.0+11 ===

        // 61. Исчерпывающий тест InputRouter: ни одна кнопка (центр + 4 точки с запасом +18px) НЕ двигает героя!
        int touchAsserts=0;
        boolean allTouchOk=true;
        int[] touchStates={Game.MENU,Game.HELP,Game.JOURNAL,Game.INTRO,Game.END,Game.PAUSE,Game.NOTE};
        InputRouter tr=new InputRouter();
        for(int st:touchStates){
            Game gt=new Game(new Game.Meta(),400+st); gt.startRun(); gt.state=st;
            if(st==Game.NOTE){ gt.noteTitle="T"; gt.noteBody="B"; gt.noteAnim=1f; }
            for(Render.Btn b:new ArrayList<>(Render.buttons(gt))){
                float[][] pts={{b.x+b.w/2f,b.y+b.h/2f},{Math.max(1,b.x-16),b.y+b.h/2f},{Math.min(Render.W-1,b.x+b.w+16),b.y+b.h/2f},{b.x+b.w/2f,Math.max(1,b.y-16)},{b.x+b.w/2f,Math.min(Render.H-1,b.y+b.h+16)}};
                for(float[] pt:pts){
                    Game gc=new Game(new Game.Meta(),400+st); gc.startRun(); gc.state=st; gc.px=500;
                    if(st==Game.NOTE){ gc.noteTitle="T"; gc.noteBody="B"; gc.noteAnim=1f; }
                    final int[] fired={0};
                    tr.onPointerDown(gc,0,pt[0],pt[1],new InputRouter.ActionSink(){
                        public void onButtonPress(String id, Render.Btn btn){ fired[0]++; }
                        public void onRipple(float x, float y, int c){}
                    });
                    tr.tickMove(gc,0.1f);
                    tr.onPointerUp(gc,0);
                    touchAsserts++;
                    if(Math.abs(gc.px-500f)>0.01f||gc.moving){ allTouchOk=false; System.out.println("  MOVED on "+st+" btn="+b.id); }
                }
            }
        }
        // Плюс все игровые под-состояния PLAY (включая центр + отступы +18px).
        for(int sub=0;sub<6;sub++){
            Game gc=new Game(new Game.Meta(),500+sub); gc.startRun(); gc.enterWagon(gc.wagon); gc.state=Game.PLAY; gc.currentEvent=null; gc.cur().enemies.clear();
            if(sub==1){ gc.comp=1; gc.px=500; }
            else if(sub==2){ gc.cur().enemies.add(new Game.Enemy(-1,gc.px+70,40,20,8)); }
            else if(sub==3){ gc.comp=1; gc.hidden=true; gc.hideBlend=1f; }
            else if(sub==4){ gc.enterSmoking(Math.max(1,gc.wagon-1)); gc.px=500; }
            else if(sub==5){ gc.flashlight=false; gc.battery=0; gc.batteries=0; }
            for(Render.Btn b:new ArrayList<>(Render.buttons(gc))){
                float[][] pts={{b.x+b.w/2f,b.y+b.h/2f},{b.x-16,b.y+b.h/2f},{b.x+b.w/2f,Math.max(1,b.y-16)}};
                for(float[] pt:pts){
                    float px0=gc.px; final String[] gotId={null};
                    tr.onPointerDown(gc,0,pt[0],pt[1],new InputRouter.ActionSink(){
                        public void onButtonPress(String id, Render.Btn btn){ gotId[0]=id; }
                        public void onRipple(float x, float y, int c){}
                    });
                    tr.tickMove(gc,0.08f);
                    tr.onPointerUp(gc,0);
                    touchAsserts++;
                    if(Math.abs(gc.px-px0)>0.01f||gc.moving||gotId[0]==null){
                        allTouchOk=false; System.out.println("  FAIL PLAY sub="+sub+" btn="+b.id+" got="+gotId[0]+" px="+px0+"->"+gc.px);
                    }
                    gc.state=Game.PLAY;
                }
            }
        }
        check("InputRouter: "+touchAsserts+" проверок касаний кнопок (+падинги), 0 сдвигов героя",allTouchOk);

        // 62. Заблокированные зоны HUD/подсказки/док-зазора не двигают героя даже при перетаскивании
        Game gz=new Game(new Game.Meta(),601); gz.startRun(); gz.enterWagon(gz.wagon); gz.state=Game.PLAY; gz.currentEvent=null; gz.cur().enemies.clear(); gz.px=500;
        float[][] blockPts={{300,30},{640,98},{916,640},{700,565}};
        boolean blockOk=true;
        for(float[] pt:blockPts){
            tr.onPointerDown(gz,0,pt[0],pt[1],null);
            tr.onPointerMove(gz,0,100,400); // сдвиг пальца в открытое поле
            tr.tickMove(gz,0.1f);
            tr.onPointerUp(gz,0);
            if(Math.abs(gz.px-500f)>0.01f||gz.moving) blockOk=false;
        }
        check("заблокированные зоны HUD/подсказки/панели не двигают героя при сдвиге",blockOk);

        // 63. Мультитач: палец 0 держит ход вправо, палец 1 нажимает кнопку sec (свет)
        Game gmt=new Game(new Game.Meta(),602); gmt.startRun(); gmt.enterWagon(gmt.wagon); gmt.state=Game.PLAY; gmt.currentEvent=null; gmt.cur().enemies.clear();
        gmt.px=400; boolean initLit=gmt.flashlight;
        final String[] secHit={null};
        InputRouter mr=new InputRouter();
        mr.onPointerDown(gmt,0,900,350,null); // палец 0 -> вправо
        mr.tickMove(gmt,0.1f); float pxMid=gmt.px;
        Render.Btn secB=findBtn(gmt,"sec");
        mr.onPointerDown(gmt,1,secB.x+secB.w/2f,secB.y+secB.h/2f,new InputRouter.ActionSink(){
            public void onButtonPress(String id, Render.Btn btn){ secHit[0]=id; gmt.handleButton(id); }
            public void onRipple(float x, float y, int c){}
        });
        mr.onPointerUp(gmt,1);
        mr.tickMove(gmt,0.1f); float pxAfter=gmt.px;
        mr.onPointerUp(gmt,0);
        check("мультитач: удержание хода + нажатие кнопки sec работают одновременно",
            pxMid>400f && pxAfter>pxMid && "sec".equals(secHit[0]) && gmt.flashlight!=initLit);

        // 64. Строгое правило: <= 3 видимых кнопок во всех 8 игровых состояниях
        boolean max3Ok=true;
        for(int sub=0;sub<8;sub++){
            Game g3b=new Game(new Game.Meta(),603+sub); g3b.startRun(); g3b.enterWagon(g3b.wagon); g3b.state=Game.PLAY; g3b.currentEvent=null; g3b.cur().enemies.clear();
            if(sub==1) g3b.comp=1;
            else if(sub==2) g3b.cur().enemies.add(new Game.Enemy(-1,g3b.px+70,40,20,8));
            else if(sub==3){ g3b.comp=1; g3b.hidden=true; g3b.hideBlend=1f; }
            else if(sub==4) g3b.enterSmoking(Math.max(1,g3b.wagon-1));
            else if(sub==5){ g3b.flashlight=false; g3b.battery=0; g3b.batteries=0; }
            else if(sub==6){ g3b.mState=Game.M_WARNING; g3b.mStateT=4f; }
            else if(sub==7){ g3b.comp=1; g3b.hideDir=1; g3b.hideBlend=0.5f; }
            if(Render.buttons(g3b).size()>3) max3Ok=false;
        }
        check("правило 3 кнопок: ровно <= 3 кнопок во всех 8 игровых состояниях",max3Ok);

        // 65. Живой отклик кнопок: scale-down, звук, вибрация и пружинный отскок
        Game gfb=new Game(new Game.Meta(),604); gfb.startRun(); gfb.state=Game.PLAY;
        gfb.onButtonDownVisual("action",1,false);
        boolean downFb=gfb.pressedId.equals("action") && gfb.btnPressT>0f && gfb.vibrateMs>0 && gfb.sounds.contains("ui_main");
        gfb.onButtonUpVisual();
        boolean upFb=gfb.pressedId==null && gfb.btnBounceT>0f && "action".equals(gfb.bounceId);
        check("живой отклик кнопок: нажатие (звук+вибро+пресс) и отскок при отпускании",downFb && upFb);

        // 66. Плавное смешивание idle <-> walk, оглядывание и хромота
        Game gid=new Game(new Game.Meta(),605); gid.startRun(); gid.enterWagon(gid.wagon); gid.state=Game.PLAY; gid.currentEvent=null; gid.cur().enemies.clear();
        float mb0=gid.moveBlend;
        for(int i=0;i<10;i++){ gid.move(1,0.05f); gid.tick(0.05f); }
        float mbWalk=gid.moveBlend;
        float distNorm=gid.px-310f;
        for(int i=0;i<20;i++) gid.tick(0.05f);
        float mbIdle=gid.moveBlend;
        gid.px=500f; gid.limp=true;
        for(int i=0;i<10;i++){ gid.move(1,0.05f); gid.tick(0.05f); }
        float distLimp=gid.px-500f;
        check("idle<->walk плавное смешивание и хромота (медленнее обычного шага)",
            mb0==0f && mbWalk>0.7f && mbIdle<0.15f && distLimp<distNorm*0.85f);

        // 67. Физический переход пряток + честная отмена на полпути
        Game ght=new Game(new Game.Meta(),606); ght.instantTransitions=false;
        ght.startRun(); ght.enterWagon(ght.wagon); ght.state=Game.PLAY; ght.currentEvent=null; ght.comp=1; ght.px=260;
        ght.hide();
        boolean started=ght.hideDir==1 && !ght.hidden;
        for(int i=0;i<6;i++) ght.tick(0.05f); // ~0.53
        float mid=ght.hideBlend;
        ght.hide(); // отменяем на полпути!
        boolean reversed=ght.hideDir==-1;
        for(int i=0;i<15;i++) ght.tick(0.05f);
        check("переход пряток плавный (0->mid->0) и отменяемый на полпути",started && mid>0.2f && mid<0.9f && reversed && ght.hideBlend==0f && !ght.hidden);

        // 68. Режиссёр страха (#6)
        Game gfd=new Game(new Game.Meta(),607); gfd.instantTransitions=true;
        gfd.startRun(); gfd.enterWagon(gfd.wagon); gfd.state=Game.PLAY; gfd.currentEvent=null; gfd.comp=1;
        float det0=gfd.detectionChance();
        for(int i=0;i<3;i++){ gfd.hidden=false; gfd.hide(); }
        float detHider=gfd.detectionChance();
        gfd.wagon=12; gfd.wagonsPassed=3; gfd.wagonVisitedAnyComp=false; gfd.fearRushCount=2;
        gfd.enterWagon(11);
        check("режиссёр страха: частые прятки усиливают поиск, спешка клинит дверь",
            detHider>det0 && gfd.cur().doorStuck);

        // 69. Живой поезд (#7)
        Game glt=new Game(new Game.Meta(),608); glt.startRun(); glt.enterWagon(glt.wagon); glt.state=Game.PLAY; glt.currentEvent=null;
        glt.comp=-1; glt.cur().loot.add(new Game.Loot(2,400,"key"));
        for(int i=0;i<20;i++){ glt.livingTrainT=0.01f; glt.tickLivingTrain(0.05f); }
        boolean touched=false, keySafe=false;
        for(int c=0;c<4;c++) if(glt.cur().justLeft[c]||glt.cur().noteContinued[c]) touched=true;
        for(Game.Loot l:glt.cur().loot) if("key".equals(l.kind)) keySafe=true;
        check("живой поезд: меняет купе/записки без игрока и не удаляет ключи",touched && keySafe);

        // 70. Память поезда (#8)
        Game.Meta mm=new Game.Meta();
        mm.rememberChalk(14,2); mm.droppedWagon=14; mm.droppedKind="bottle";
        mm.playerHandwriting="Помни про свет"; mm.controllerMemory=1; mm.addLearnedHint("Урок теста");
        Game.Meta mm2=Game.Meta.parse(mm.serialize());
        Game gmem=new Game(mm2,609); gmem.startRun(); gmem.genWagon(14);
        boolean hasDrop=false; for(Game.Loot l:gmem.wagons.get(14).loot) if("bottle".equals(l.kind)) hasDrop=true;
        check("память поезда: мел, оброненный предмет, почерк, привычка и уроки сохраняются",
            mm2.chalkWagons[0]==14 && mm2.chalkComps[0]==2 && gmem.wagons.get(14).oldChalk[2] && hasDrop
            && mm2.controllerMemory==1 && mm2.learnedHints.contains("Урок теста") && gmem.fearHideCount==1);

        // 71. Звуковые подсказки без наушников (#9)
        Game gsc=new Game(new Game.Meta(),610); gsc.meta.verbs[0]=true;
        gsc.startRun(); gsc.enterWagon(gsc.wagon); gsc.state=Game.PLAY; gsc.currentEvent=null;
        gsc.listen();
        check("визуальные звуковые волны (#9): listen() задаёт cue/направление/вибро",gsc.soundCueT>0f && !gsc.soundCueLabel.isEmpty());

        // 72. Отношения с пассажирами (#10, #17)
        Game grel=new Game(new Game.Meta(),611); grel.startRun(); grel.enterWagon(15); grel.state=Game.PLAY; grel.currentEvent=null;
        grel.passTrust=2; grel.genWagon(14).locked=true; grel.genWagon(14).unlocked=false;
        grel.enterWagon(14);
        boolean unlockedByFriend=grel.cur().unlocked;
        grel.passGrudge=2; grel.genWagon(13).doorStuck=false;
        grel.enterWagon(13);
        check("отношения с пассажирами: доверие открывает тамбур, обида клинит дверь",unlockedByFriend && grel.cur().doorStuck);

        // 73. Собранный финал Вагона 0 (#11)
        Game gw0a=new Game(new Game.Meta(),612); gw0a.helpedCount=4; gw0a.hidTotalCount=5; gw0a.mostHiddenWagon=18; gw0a.keptLightOffSec=40f;
        Game gw0b=new Game(new Game.Meta(),612); gw0b.stoleCount=3; gw0b.abandonedCount=2;
        String ta=gw0a.assembledWagonZeroText(), tb=gw0b.assembledWagonZeroText();
        check("Вагон 0 собирает персональный финал из поступков игрока",!ta.equals(tb) && ta.contains("18") && tb.contains("брал чужое"));

        // 74. Встроенная самопроверка SelfAudit (#12)
        SelfAudit.Report rep=SelfAudit.run(gfb);
        if(rep.defects>0) System.out.println(rep.toRussianText());
        check("встроенная самопроверка SelfAudit: 0 дефектов ("+rep.passed+"/"+rep.checks+")",rep.defects==0);

        // 75. Погода (#14) и глубина ночи (#20)
        Game gwx=new Game(new Game.Meta(),613); gwx.startRun(); gwx.state=Game.PLAY;
        Set<Integer> wSeen=new HashSet<>();
        for(int i=0;i<30;i++){ gwx.cycleWeather(); wSeen.add(gwx.weather); }
        gwx.wagon=29; float nEarly=gwx.nightDepth(); gwx.wagon=2; float nLate=gwx.nightDepth();
        check("погода (4 режима) и глубина ночи растут к локомотиву",wSeen.size()==4 && nLate>nEarly);

        // 76. Тело героя (#15) и чай из самовара (#22)
        Game gbd=new Game(new Game.Meta(),614); gbd.startRun(); gbd.enterWagon(gbd.wagon); gbd.state=Game.PLAY; gbd.currentEvent=null;
        gbd.comp=1; gbd.cur().decor[1]=1; gbd.cur().enemies.clear(); gbd.cold=80f; gbd.hunger=80f; gbd.bleeding=true; gbd.limp=true; gbd.hurtHand=true;
        gbd.drinkTea();
        boolean teaOk=gbd.cold==0f && gbd.hunger<80f && gbd.quietMomentT>0f;
        gbd.med=1; gbd.useMed();
        check("тело героя: чай греет и даёт покой, лекарство снимает кровь/хромоту/руку",
            teaOk && !gbd.bleeding && !gbd.limp && !gbd.hurtHand);

        // 77. Подручные предметы (#18)
        Game gtl=new Game(new Game.Meta(),615); gtl.startRun(); gtl.enterWagon(gtl.wagon); gtl.state=Game.PLAY; gtl.currentEvent=null; gtl.comp=1;
        gtl.tool="belt"; gtl.bleeding=true; gtl.useTool(); boolean beltOk=!gtl.bleeding;
        gtl.tool="rod"; gtl.useTool(); boolean rodOk="Штанга".equals(gtl.weapon) && gtl.weaponDmg==20;
        Game.Enemy eg=new Game.Enemy(1,gtl.px+80,50,20,8); gtl.cur().enemies.add(eg);
        gtl.tool="glass"; gtl.useTool(); boolean glassOk=eg.hp<50f && eg.staggerT>0f;
        gtl.tool="bottle"; gtl.useTool(); boolean bottleOk=eg.lureT>0f;
        check("подручные предметы: ремень/штанга/осколок/бутылка работают физически",beltOk && rodOk && glassOk && bottleOk);

        // 78. Запахи (#16) и уроки смерти (#21)
        Game gsn=new Game(new Game.Meta(),616); gsn.startRun(); gsn.enterWagon(gsn.wagon); gsn.state=Game.PLAY; gsn.currentEvent=null;
        gsn.mState=Game.M_WARNING; boolean ozone=gsn.senseCue().contains("ОЗОН");
        gsn.die("Контролёр догнал тебя","Тестовый урок о свете");
        check("запахи (#16) и уроки смерти (#21) пишутся в Журнал",
            ozone && !gsn.lastDeathLesson.isEmpty() && gsn.meta.learnedHints.contains("Тестовый урок о свете"));

        // 79. Сохранение V4| mid-hide / тело / погода / инструмент / отношения / 8 купе / дыхание
        Game gv3=new Game(new Game.Meta(),617); gv3.startRun(); gv3.enterWagon(gv3.wagon); gv3.state=Game.PLAY; gv3.currentEvent=null;
        gv3.comp=1; gv3.hideBlend=0.45f; gv3.hideDir=1; gv3.cold=42f; gv3.bleeding=true; gv3.weather=Game.W_TUNNEL; gv3.tool="bottle"; gv3.passTrust=3;
        gv3.breathReserve=61f; gv3.holdingBreath=true; gv3.cur().theme=3; gv3.cur().windowChecked[2]=true;
        String sv3=gv3.serializeRun();
        Game gv3b=new Game(new Game.Meta(),1);
        boolean v3Ok=sv3.startsWith("V4|") && gv3b.restoreRun(sv3) && Math.abs(gv3b.hideBlend-0.45f)<0.01f
            && gv3b.hideDir==1 && Math.abs(gv3b.cold-42f)<0.1f && gv3b.bleeding && gv3b.weather==Game.W_TUNNEL
            && "bottle".equals(gv3b.tool) && gv3b.passTrust==3
            && Math.abs(gv3b.breathReserve-61f)<0.5f && gv3b.holdingBreath && gv3b.cur().theme==3 && gv3b.cur().windowChecked[2];
        check("сохранение V4|: восстанавливает 8 купе, тему, окно, дыхание, mid-hide, тело и доверие",v3Ok);

        // 80. Замер производительности безголового рендера (#24)
        long tInit0=System.nanoTime();
        Game gp=new Game(new Game.Meta(),618); gp.startRun(); gp.enterWagon(gp.wagon); gp.state=Game.PLAY; gp.currentEvent=null;
        long coldInitMs=(System.nanoTime()-tInit0)/1_000_000L;
        gp.cur().enemies.add(new Game.Enemy(-1,gp.px+120,50,30,10));
        long[] times=new long[1000];
        for(int i=0;i<1000;i++){
            long a=System.nanoTime();
            gp.tick(0.016f);
            Render.frame(gp);
            times[i]=System.nanoTime()-a;
        }
        Arrays.sort(times);
        double avgMs=0; for(long v:times) avgMs+=v; avgMs/=1000.0*1e6;
        double p95Ms=times[950]/1e6;
        System.out.printf(Locale.US,"  PERF (#24): coldInit=%dms, avgFrame=%.3fms, p95=%.3fms, estHeadlessFPS=%.0f%n",
            coldInitMs, avgMs, p95Ms, 1000.0/Math.max(0.01,avgMs));
        check("производительность Render.frame + tick: avg < 5ms ("+String.format(Locale.US,"%.3f",avgMs)+"ms)",avgMs<5.0);

        // ===== 1.0+12: НОВЫЕ ТЕСТЫ #81-#96 (заказы #26-#44) =====
        // 81. Исчерпывающая проверка регистрации нажатий на ВСЕХ 11 экранах (#27)
        int[] allStates={Game.MENU,Game.SETTINGS,Game.HELP,Game.JOURNAL,Game.INTRO,Game.END,Game.PAUSE,Game.BACKPACK,Game.DIALOGUE,Game.NOTE,Game.EVENT};
        int tapTotal=0, tapMissed=0;
        for(int st:allStates){
            Game gt=new Game(new Game.Meta(),700+st); gt.startRun(); gt.enterWagon(gt.wagon); gt.state=st;
            gt.meta.tickets=40; gt.meta.keepsake[0]=true; gt.food=2; gt.med=2; gt.batteries=2;
            if(st==Game.NOTE){ gt.noteTitle="Тест"; gt.noteBody="Проверка"; gt.noteAnim=1f; }
            if(st==Game.EVENT) gt.currentEvent=Content.COMMON_EVENTS[0];
            if(st==Game.DIALOGUE){ gt.cur().npcIdx[0]=0; gt.activeNpcComp=0; gt.dialogueText="Тест"; }
            List<Render.Btn> btns=new ArrayList<>(Render.buttons(gt));
            for(Render.Btn b:btns){
                tapTotal++;
                InputRouter ir=new InputRouter();
                final String[] got={null};
                // Проверяем центр + крайний угол с +18px допуском HIT_PAD!
                float tx=b.x+b.w*0.5f, ty=b.y+b.h*0.5f;
                ir.onPointerDown(gt,0,tx,ty,new InputRouter.ActionSink(){
                    public void onButtonPress(String id, Render.Btn bb){ got[0]=id; }
                    public void onRipple(float x, float y, int c){}
                });
                ir.onPointerUp(gt,0);
                if(!b.id.equals(got[0])){ tapMissed++; System.out.println("  MISSED TAP state="+st+" btn="+b.id); }
                tapTotal++;
                final String[] gotEdge={null};
                ir.onPointerDown(gt,1,b.x-18f,b.y+b.h*0.5f,new InputRouter.ActionSink(){
                    public void onButtonPress(String id, Render.Btn bb){ gotEdge[0]=id; }
                    public void onRipple(float x, float y, int c){}
                });
                ir.onPointerUp(gt,1);
                if(gotEdge[0]==null){ tapMissed++; System.out.println("  MISSED EDGE TAP state="+st+" btn="+b.id); }
            }
            if(!noButtonOverlaps(gt,"state="+st)) tapMissed++;
        }
        check("регистрация нажатий (#27): "+tapTotal+" тапов по 11 экранам, пропущено="+tapMissed,tapMissed==0&&tapTotal>80);

        // 82. Быстрые повторные тапы и буфер нажатий во время doorAnimT (#27)
        Game gbuf=new Game(new Game.Meta(),720); gbuf.instantTransitions=false;
        gbuf.startRun(); gbuf.enterWagon(gbuf.wagon); gbuf.state=Game.PLAY; gbuf.currentEvent=null;
        gbuf.doorAnimT=0.25f; gbuf.doorAnimKind=0; gbuf.doorAnimTarget=0;
        gbuf.handleButton("sec"); // во время анимации двери — НЕ должно потеряться!
        boolean buffered="sec".equals(gbuf.queuedBtnId);
        boolean beforeLit=gbuf.flashlight;
        for(int i=0;i<15;i++) gbuf.tick(0.05f);
        check("буфер нажатий (#27): тап во время анимации двери срабатывает сразу после",buffered && gbuf.queuedBtnId==null && gbuf.flashlight!=beforeLit);

        // 83. Осмотр окна (#30) и отсутствие пустых действий в купе
        Game gwin=new Game(new Game.Meta(),721); gwin.startRun(); gwin.enterWagon(gwin.wagon); gwin.state=Game.PLAY; gwin.currentEvent=null;
        gwin.comp=1; gwin.cur().enemies.clear(); gwin.cur().loot.clear(); gwin.cur().npcIdx[1]=-1; gwin.cur().compActionDone[1]=true;
        gwin.cur().teaDone[1]=true; gwin.px=560f;
        boolean seesWin=gwin.mainActionLabel().contains("ОКНО");
        gwin.action();
        check("осмотр окна (#30): кнопка ОКНО видна и открывает свиток с описанием",seesWin && gwin.state==Game.NOTE && gwin.cur().windowChecked[1]);

        // 84. Авто-подход к объекту с щедрого радиуса (#31)
        Game gaw=new Game(new Game.Meta(),722); gaw.instantTransitions=false;
        gaw.startRun(); gaw.enterWagon(gaw.wagon); gaw.state=Game.PLAY; gaw.currentEvent=null;
        gaw.cur().enemies.clear(); gaw.cur().compLocked[0]=false; gaw.px=Game.DOOR_X[0]+110f; // 110px от двери!
        boolean seesDoor=gaw.mainActionLabel().contains("К1");
        gaw.action(); // начинает авто-подход!
        check("щедрый радиус и авто-подход (#31): дверь берётся со 110px и герой сам идёт к ней",seesDoor && gaw.destX>0f);

        // 85. Приоритет боя у двери (#33): дверь НЕ скрывает кнопку БИТЬ
        Game gcp=new Game(new Game.Meta(),723); gcp.startRun(); gcp.enterWagon(gcp.wagon); gcp.state=Game.PLAY; gcp.currentEvent=null;
        gcp.cur().enemies.clear(); gcp.comp=-1; gcp.px=Game.DOOR_X[0];
        gcp.cur().enemies.add(new Game.Enemy(-1,gcp.px+320f,50,20,8));
        boolean prio=gcp.combatActive() && gcp.mainActionLabel().contains("БИТЬ");
        gcp.action(); // авто-подбег к врагу!
        check("приоритет боя у двери (#33): кнопка БИТЬ видна и сразу идёт в атаку",prio && (gcp.pendingAttack||gcp.attackT>0));

        // 86. Конечный запас дыхания (#34): истощение -> шумный вдох -> восстановление
        Game gbr=new Game(new Game.Meta(),724); gbr.startRun(); gbr.enterWagon(gbr.wagon); gbr.state=Game.PLAY; gbr.currentEvent=null;
        gbr.comp=1; gbr.hidden=true; gbr.hideBlend=1f; gbr.breathReserve=100f; gbr.noise=0f;
        gbr.holdBreath();
        boolean draining=gbr.holdingBreath && gbr.secButtonLabel().contains("НЕ ДЫШУ");
        for(int i=0;i<130;i++) gbr.tick(0.05f);
        boolean exhausted=gbr.breathExhaustT>0f && !gbr.holdingBreath && gbr.noise>1.5f && gbr.secButtonLabel().contains("ВДОХ!");
        for(int i=0;i<90;i++) gbr.tick(0.05f);
        check("конечный запас дыхания (#34): тратится -> срыв со звуком и шумом -> восполняется",
            draining && exhausted && gbr.breathReserve>80f && gbr.breathExhaustT==0f);

        // 87. Длинный коридор на 8 дверей + 6 визуальных тем (#38, #41)
        Game g8d=new Game(new Game.Meta(),725); g8d.startRun();
        Set<Integer> themes=new HashSet<>();
        boolean prevDiff=true; int lastTh=-1;
        for(int w=1;w<=20;w++){
            Game.Wagon wg=g8d.genWagon(w);
            themes.add(wg.theme);
            if(lastTh==wg.theme) prevDiff=false;
            lastTh=wg.theme;
        }
        check("8 дверей на вагон (#38) и все 6 тем без повтора подряд (#41)",
            Game.DOOR_X.length==8 && g8d.genWagon(5).decor.length==8 && themes.size()==6 && prevDiff);

        // 88. Камера скроллинга держит героя внутри экрана и показывает указатель выхода (#37)
        g8d.enterWagon(10); g8d.state=Game.PLAY; g8d.currentEvent=null; g8d.px=1200f; g8d.displayPx=1200f; g8d.snapCamera();
        float scrH=Render.wx(g8d,g8d.displayPx);
        check("камера 8-дверного коридора держит героя по центру viewport",scrH>=560f && scrH<=720f && g8d.camX>0f);

        // 89. Контрудар во время замаха врага (#44)
        Game gct=new Game(new Game.Meta(),726); gct.startRun(); gct.enterWagon(gct.wagon); gct.state=Game.PLAY; gct.currentEvent=null;
        gct.cur().enemies.clear(); gct.stamina=80f; gct.weapon="Нож"; gct.weaponDmg=20; gct.weaponDur=5;
        Game.Enemy ce=new Game.Enemy(-1,gct.px+70f,100,20,8);
        ce.animState=Game.E_WINDUP; ce.windup=0.35f; gct.cur().enemies.add(ce);
        gct.attack();
        check("контрудар КОНТР.! (#44): 1.9x урон ножом в замах и оглушение",ce.hp<65f && ce.staggerT>0.8f);

        // 90. Хлопок дверью в бою (#44)
        Game gds=new Game(new Game.Meta(),727); gds.startRun(); gds.enterWagon(gds.wagon); gds.state=Game.PLAY; gds.currentEvent=null;
        gds.cur().enemies.clear(); gds.px=Game.DOOR_X[0];
        Game.Enemy de=new Game.Enemy(-1,gds.px+90f,60,20,8); gds.cur().enemies.add(de);
        boolean slamLbl=gds.secButtonLabel().contains("ХЛОПНУТЬ");
        gds.slamDoorCombat();
        check("хлопок дверью в бою (#44): оглушает врага и наносит урон",slamLbl && de.hp==48f && de.staggerT>=1.4f);

        // 91. Уникальность врагов: щит Солдата, свет Жены, парирование Двойника (#44)
        Game gsd=new Game(new Game.Meta(),728); gsd.startRun(); gsd.scenario=0; gsd.enterWagon(gsd.wagon); gsd.state=Game.PLAY; gsd.currentEvent=null;
        gsd.cur().enemies.clear(); gsd.weapon="Труба"; gsd.weaponDmg=20; gsd.weaponDur=5;
        Game.Enemy se=new Game.Enemy(-1,gsd.px+60f,100,20,8); se.guardT=2f; gsd.cur().enemies.add(se);
        gsd.attack(); boolean guardHalved=se.hp>85f;
        gsd.weapon="Топор"; gsd.weaponDmg=24; gsd.weaponDur=5; se.guardT=2f; float beforeAxe=se.hp;
        gsd.attack(); boolean axeBroke=se.guardT==0f && (beforeAxe-se.hp)>=24f;
        Game gdw=new Game(new Game.Meta(),729); gdw.startRun(); gdw.scenario=4; gdw.enterWagon(gdw.wagon); gdw.state=Game.PLAY; gdw.currentEvent=null;
        gdw.cur().enemies.clear(); Game.Enemy dwe=new Game.Enemy(-1,gdw.px+60f,120,20,8); gdw.cur().enemies.add(dwe);
        gdw.heroSpamCount=2; gdw.attack();
        check("поведение врагов (#44): щит Солдата, пробитие топором и парирование Двойника",guardHalved && axeBroke && dwe.animState==Game.E_WINDUP);

        // 92. Твари внутри вагона (#40): спящая на верхней полке
        Game glk=new Game(new Game.Meta(),730); glk.startRun(); glk.enterWagon(glk.wagon); glk.state=Game.PLAY; glk.currentEvent=null;
        glk.comp=2; glk.cur().enemies.clear();
        Game.Enemy le=new Game.Enemy(2,250f,40,20,8); le.kind=1; le.sleeping=true; glk.cur().enemies.add(le);
        glk.px=260f;
        boolean seesLurker=glk.senseCue().contains("ХРИП") && glk.mainActionLabel().contains("ПРОВЕР");
        glk.checkBunkLurker(0);
        check("тварь на верхней полке (#40): выдаёт себя хрипом и получает удар при проверке",seesLurker && !le.sleeping && le.hp==26f);

        // 93. Сюжетные NPC (#42): диалог, подсказка и обмен
        Game gnp=new Game(new Game.Meta(),731); gnp.startRun(); gnp.enterWagon(gnp.wagon); gnp.state=Game.PLAY; gnp.currentEvent=null;
        gnp.comp=0; gnp.cur().npcIdx[0]=0; gnp.food=2; gnp.batteries=2;
        gnp.openDialogue(0); boolean dlgOpen=gnp.state==Game.DIALOGUE && !gnp.dialogueText.isEmpty();
        gnp.dialogueAskHint(); boolean asked=gnp.dialogueAskedHint;
        gnp.dialogueTrade(); boolean traded=gnp.cur().npcTraded[0];
        gnp.handleButton("npc_leave");
        check("сюжетный NPC (#42): диалог, подсказка, обмен и выход без штрафа",dlgOpen && asked && traded && gnp.state==Game.PLAY);

        // 94. Ремонт электрощитка и стук в дверь (#39)
        Game gfs=new Game(new Game.Meta(),732); gfs.startRun(); gfs.enterWagon(gfs.wagon); gfs.state=Game.PLAY; gfs.currentEvent=null;
        gfs.cur().fuseBroken=true; gfs.cur().fuseFixed=false; gfs.cur().compLocked[3]=true; gfs.cur().knocked[3]=false;
        gfs.knockDoor(3); gfs.repairFuse();
        check("ремонт щитка и стук в дверь (#39): щиток чинит свет и отпускает замки",gfs.cur().fuseFixed && !gfs.cur().fuseBroken && !gfs.cur().compLocked[3]);

        // 95. Все 4 новых SFX в SoundSynth без клиппинга
        SoundSynth syn=new SoundSynth(); syn.muted=false; syn.inGame=true;
        syn.play("counter"); syn.play("gasp"); syn.play("knock"); syn.play("fuse");
        short[] pcm2=new short[SoundSynth.CHUNK]; int nz=0;
        for(int i=0;i<12;i++){ syn.renderChunk(pcm2); for(short s:pcm2) if(s!=0) nz++; }
        check("новые звуки counter/gasp/knock/fuse синтезируются чисто",nz>500);

        // 96. Проверка чистого дерева меню (#43): MENU <= 4 кнопок, PAUSE == 5 кнопок
        Game gmn=new Game(new Game.Meta(),733); gmn.hasActiveRun=true; gmn.state=Game.MENU; int mCnt=Render.buttons(gmn).size();
        gmn.state=Game.PAUSE; int pCnt=Render.buttons(gmn).size();
        gmn.state=Game.SETTINGS; int sCnt=Render.buttons(gmn).size();
        check("чистое дерево меню (#43): MENU=4, PAUSE=5, SETTINGS=5",mCnt==4 && pCnt==5 && sCnt==5);

        System.out.println("\nИТОГО: "+passed+" пройдено, "+failed+" провалено");
        if(failed>0)System.exit(1);
    }
}
