import com.danil.trainhorror.*;
import java.util.*;

// Тесты логики, контента, сериализации и геометрии кнопок без Android.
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
        check("шанс обнаружения в [0.03,0.85]",quiet>=0.03f&&loud<=0.85f);

        // 10-12. Бой
        Game g3=new Game(new Game.Meta(),9); g3.startRun(); g3.state=Game.PLAY; g3.enterWagon(g3.wagon);
        Game.Enemy e=new Game.Enemy(-1,g3.px+60,20,0,5); g3.cur().enemies.add(e);
        g3.weapon="Труба"; g3.weaponDmg=25; g3.weaponDur=1; g3.stamina=100;
        g3.attack();
        check("обычный враг умирает от оружия",e.dead);
        check("оружие ломается по прочности",g3.weapon.isEmpty());
        g3.gun=true; g3.ammo=2; Game.Enemy e2=new Game.Enemy(-1,g3.px+200,100,0,5); g3.cur().enemies.add(e2);
        g3.facing=1; g3.shoot();
        check("выстрел тратит патрон и ранит",g3.ammo==1&&e2.hp<100);

        // 13-14. Сценарии и колоды
        boolean scenOk=Content.SCENARIOS.length==5;
        Set<String> monsters=new HashSet<>(), enemies=new HashSet<>();
        for(int i=0;i<5;i++){
            monsters.add(Content.SCENARIOS[i].monsterName);
            enemies.add(Content.SCENARIOS[i].enemyName);
            if(Content.SCENARIO_EVENTS[i].length<3)scenOk=false;
            if(Content.SCENARIOS[i].memories.length!=5)scenOk=false;
            if(Content.SCENARIOS[i].endingAccept.isEmpty()||Content.SCENARIOS[i].endingEscape.isEmpty()
               ||Content.SCENARIOS[i].endingStay.isEmpty())scenOk=false;
        }
        check("5 сценариев: общий маскот, уникальные враги, события, воспоминания, финалы",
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
        m.truth[2]=4; m.keepsake[2]=true; m.chosenKeepsake=2; m.muted=true;
        m.lastDeathWagon=14; m.lostFood=2; m.lostMed=1; m.lostBat=20; m.seenWagonType[1]=true;
        Game.Meta m2=Game.Meta.parse(m.serialize());
        check("мета сериализуется и читается без потерь",
            m2.tickets==17&&m2.upgrades[0]==2&&m2.verbs[0]&&m2.truth[2]==4&&m2.chosenKeepsake==2
            &&m2.lastDeathWagon==14&&m2.lostFood==2&&m2.seenWagonType[1]&&m2.muted);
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
        Game g7=new Game(new Game.Meta(),19); g7.startRun(); g7.state=Game.PLAY; g7.enterWagon(g7.wagon);
        g7.hp=100; g7.graceT=0; g7.mWagon=g7.wagon; g7.mLoc=-1; g7.mX=g7.px;
        for(int i=0;i<30;i++)g7.tick(0.1f);
        check("монстр ловит, ранит и отходит (нет вечной блокировки)",
            g7.hp<100&&g7.mWagon>g7.wagon&&g7.state==Game.PLAY);

        // 22. Симуляция 60 забегов
        boolean simOk=true;
        for(int seed=0;seed<60;seed++){
            Game g=new Game(new Game.Meta(),seed*31); g.startRun(); g.state=Game.PLAY; g.enterWagon(g.wagon);
            Random r=new Random(seed);
            for(int step=0;step<3000&&g.state!=Game.END;step++){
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

        // 26. Новые проверки: курилка (вперёд всегда вправо, назад всегда влево)
        Game gs=new Game(new Game.Meta(),33); gs.startRun(); gs.state=Game.PLAY; gs.wagon=10; gs.enterWagon(10);
        gs.enterSmoking(9);
        boolean smokeDirOk = gs.smoking && gs.smokeLeftWagon==10 && gs.smokeRightWagon==9 && gs.px<300;
        gs.px=850; gs.action();
        smokeDirOk = smokeDirOk && !gs.smoking && gs.wagon==9 && gs.px<200;
        gs.enterSmoking(10);
        smokeDirOk = smokeDirOk && gs.smoking && gs.smokeLeftWagon==10 && gs.smokeRightWagon==9 && gs.px>700;
        gs.px=120; gs.action();
        smokeDirOk = smokeDirOk && !gs.smoking && gs.wagon==10 && gs.px>750;
        check("курилка: вперёд всегда справа, назад всегда слева",smokeDirOk);

        // 27. Событие «Стук изнутри» без ключа не даёт бесплатные предметы
        Game ge=new Game(new Game.Meta(),44); ge.startRun(); ge.state=Game.PLAY; ge.keys=0; ge.med=0; ge.battery=50;
        ge.currentEvent = Content.COMMON_EVENTS[2]; ge.state=Game.EVENT; ge.endingChoice=false;
        ge.chooseEvent(0);
        check("событие «Стук изнутри» без ключа не выдаёт награду",ge.med==0&&ge.battery==50&&ge.state==Game.PLAY);

        // 28. Памятные вещи: жетон друга (#0) даёт +3 к урону в ближнем бою
        Game.Meta mk0=new Game.Meta(); mk0.chosenKeepsake=0;
        Game gk0=new Game(mk0,55); gk0.startRun(); gk0.state=Game.PLAY; gk0.enterWagon(gk0.wagon);
        Game.Enemy ek=new Game.Enemy(-1,gk0.px+50,50,0,5); gk0.cur().enemies.add(ek);
        gk0.weapon=""; gk0.stamina=100; gk0.attack();
        check("жетон друга (#0) даёт +3 урона (13 вместо 10)",ek.hp==37f);

        // 29. Сохранение и восстановление активного забега
        Game gr=new Game(new Game.Meta(),77); gr.startRun(); gr.state=Game.PLAY; gr.enterWagon(gr.wagon);
        gr.food=4; gr.med=3; gr.keys=2; gr.weapon="Топор"; gr.weaponDmg=22; gr.weaponDur=5; gr.memories=2;
        String snap=gr.serializeRun();
        Game gr2=new Game(new Game.Meta(),1);
        boolean restOk=gr2.restoreRun(snap);
        check("сохранение и восстановление активного забега",
            restOk && gr2.hasActiveRun && gr2.wagon==gr.wagon && gr2.food==4 && gr2.med==3
            && gr2.keys==2 && "Топор".equals(gr2.weapon) && gr2.memories==2);

        // 30. Прятки защищают от обычного врага в купе
        Game gh=new Game(new Game.Meta(),88); gh.startRun(); gh.enterWagon(gh.wagon); gh.state=Game.PLAY; gh.currentEvent=null;
        gh.comp=1; gh.px=220; gh.hidden=true; gh.hp=100; gh.graceT=100;
        gh.cur().enemies.add(new Game.Enemy(1,240,40,30,15));
        for(int i=0;i<50;i++) gh.tick(0.05f);
        check("прятки под полкой защищают от обычного врага",gh.hp==100);

        // 31. Проверка аномалии «Тишина» и «Окна-зеркала» и «Тяжёлый воздух»
        Game ga=new Game(new Game.Meta(),91); ga.startRun(); ga.enterWagon(ga.wagon); ga.state=Game.PLAY; ga.currentEvent=null;
        ga.cur().anomaly=1; float s0=ga.sanity; ga.tick(1.0f); float dHeavy=s0-ga.sanity;
        ga.cur().anomaly=-1; s0=ga.sanity; ga.tick(1.0f); float dNorm=s0-ga.sanity;
        check("аномалия «Тяжёлый воздух» усиливает потерю рассудка",dHeavy>dNorm*1.5f);

        // 32. Вход Контролёра в купе — у правой двери, уход через дверь
        Game gm=new Game(new Game.Meta(),99); gm.startRun(); gm.enterWagon(gm.wagon); gm.state=Game.PLAY; gm.currentEvent=null;
        gm.graceT=0; gm.comp=1; gm.hidden=true; gm.mWagon=gm.wagon; gm.mLoc=-1; gm.mX=Game.DOOR_X[1]; gm.mEnterT=2.55f;
        gm.tick(0.1f);
        check("Контролёр входит в купе у правой двери (не в центре)",gm.mLoc==1&&gm.mX>800f);

        // 33. Геометрия UI: ни одна кнопка не пересекается и не выходит за 1280x720
        boolean uiOk=true;
        Game.Meta mu=new Game.Meta();
        for(int i=0;i<5;i++){ mu.truth[i]=3; mu.scenarioWin[i]=true; mu.keepsake[i]=true; }
        mu.verbs[0]=true; mu.verbs[1]=true; mu.verbs[4]=true; mu.chosenKeepsake=1; mu.tickets=20;
        Game gu=new Game(mu,123);
        gu.state=Game.MENU; gu.hasActiveRun=true; uiOk &= noButtonOverlaps(gu,"MENU");
        gu.state=Game.HELP; uiOk &= noButtonOverlaps(gu,"HELP");
        gu.state=Game.JOURNAL; uiOk &= noButtonOverlaps(gu,"JOURNAL");
        gu.startRun(); gu.state=Game.INTRO; uiOk &= noButtonOverlaps(gu,"INTRO");
        gu.state=Game.PLAY; gu.enterWagon(gu.wagon); gu.gun=true; gu.ammo=3; gu.px=Game.DOOR_X[1];
        uiOk &= noButtonOverlaps(gu,"PLAY_CORR_DOOR");
        gu.cur().enemies.add(new Game.Enemy(-1,gu.px+100,40,30,10));
        uiOk &= noButtonOverlaps(gu,"PLAY_COMBAT_WITH_ACTION");
        gu.comp=1; gu.px=Game.EXIT_X; gu.cur().enemies.add(new Game.Enemy(1,600,40,30,10));
        uiOk &= noButtonOverlaps(gu,"PLAY_COMP_COMBAT");
        gu.hidden=true; uiOk &= noButtonOverlaps(gu,"PLAY_HIDE");
        gu.hidden=false; gu.enterSmoking(gu.wagon-1); uiOk &= noButtonOverlaps(gu,"PLAY_SMOKE");
        gu.smoking=false; gu.locomotive(); uiOk &= noButtonOverlaps(gu,"EVENT_LOCO");
        gu.wagonZero(); uiOk &= noButtonOverlaps(gu,"EVENT_WAGON0");
        gu.chooseEvent(0); uiOk &= noButtonOverlaps(gu,"END");
        check("геометрия интерфейса: 0 пересечений кнопок во всех экранах",uiOk);

        // 34. Событие «Стук изнутри» в закрытом вагоне с последним ключом не создаёт софтлок
        Game g34=new Game(new Game.Meta(),105); g34.startRun(); g34.enterWagon(g34.wagon); g34.state=Game.PLAY;
        g34.cur().locked=true; g34.cur().unlocked=false; g34.cur().loot.clear();
        g34.keys=1; g34.hp=100; g34.med=0; g34.battery=50;
        g34.currentEvent=Content.COMMON_EVENTS[2]; g34.state=Game.EVENT; g34.endingChoice=false;
        g34.chooseEvent(0);
        check("«Стук изнутри» в закрытом вагоне не забирает последний ключ",
            g34.keys==1 && g34.med==1 && g34.battery==65 && g34.hp==96 && g34.state==Game.PLAY);

        System.out.println("\nИТОГО: "+passed+" пройдено, "+failed+" провалено");
        if(failed>0)System.exit(1);
    }
}
