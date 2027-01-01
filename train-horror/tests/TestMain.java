import com.danil.trainhorror.*;

// Тесты логики без Android: javac + java, ненулевой выход при провале.
public class TestMain {
    static int passed=0, failed=0;
    static void check(String name, boolean ok){
        if(ok){passed++; System.out.println("OK   "+name);}
        else {failed++; System.out.println("FAIL "+name);}
    }
    public static void main(String[] args){
        // Генерация: старт в диапазоне, сложность растёт к локомотиву.
        boolean startOk=true;
        for(int seed=0;seed<300;seed++){
            Game g=new Game(new Game.Meta(),seed); g.startRun();
            if(g.startWagon<2||g.startWagon>30)startOk=false;
        }
        check("старт случайный вагон 2..30",startOk);
        check("сложность вагон1 > вагон20 > вагон30",
            Game.difficulty(1)>Game.difficulty(20)&&Game.difficulty(20)>Game.difficulty(30));

        // Ключ всегда достижим до закрытой двери (нет софтлока).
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

        // Режиссёр: с запасом давит, без ресурсов подыгрывает.
        Game rich=new Game(new Game.Meta(),42); rich.startRun(); rich.state=Game.PLAY;
        rich.hp=100; rich.sanity=100; rich.battery=100; rich.ammo=10; rich.food=5; rich.med=5; rich.gun=true; rich.weaponDmg=30;
        Game poor=new Game(new Game.Meta(),42); poor.startRun(); poor.state=Game.PLAY;
        poor.hp=25; poor.sanity=20; poor.battery=5; poor.ammo=0; poor.food=0; poor.med=0; poor.gun=false; poor.weaponDmg=8;
        check("режиссёр давит при запасе ресурсов",rich.director()==1);
        check("режиссёр подыгрывает при нехватке",poor.director()==-1);

        // Шанс обнаружения: свет/шум повышают, мета понижает, границы честные.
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

        // Бой: оружие ломается, патроны тратятся, монстра нельзя убить атакой.
        Game g3=new Game(new Game.Meta(),9); g3.startRun(); g3.state=Game.PLAY; g3.enterWagon(g3.wagon);
        Game.Enemy e=new Game.Enemy(-1,g3.px+60,20,0,5); g3.cur().enemies.add(e);
        g3.weapon="Труба"; g3.weaponDmg=25; g3.weaponDur=1; g3.stamina=100;
        g3.attack();
        check("обычный враг умирает от оружия",e.dead);
        check("оружие ломается по прочности",g3.weapon.isEmpty());
        g3.gun=true; g3.ammo=2; Game.Enemy e2=new Game.Enemy(-1,g3.px+200,100,0,5); g3.cur().enemies.add(e2);
        g3.facing=1; g3.shoot();
        check("выстрел тратит патрон и ранит",g3.ammo==1&&e2.hp<100);

        // Пять сценариев: свои враги/монстры/события/финалы, колоды не пустые.
        boolean scenOk=Content.SCENARIOS.length==5;
        java.util.Set<String> monsters=new java.util.HashSet<>(), enemies=new java.util.HashSet<>();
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

        // События соответствуют сценарию: триггер берёт из сценарной или общей колоды.
        boolean evOk=true;
        for(int seed=0;seed<200;seed++){
            Game g=new Game(new Game.Meta(),seed); g.startRun(); g.state=Game.PLAY;
            g.triggerEvent();
            boolean inDeck=false;
            for(Content.Event ev:Content.SCENARIO_EVENTS[g.scenario]) if(ev==g.currentEvent)inDeck=true;
            for(Content.Event ev:Content.COMMON_EVENTS) if(ev==g.currentEvent)inDeck=true;
            // Чужая сценарная колода недопустима.
            for(int s=0;s<5;s++) if(s!=g.scenario)
                for(Content.Event ev:Content.SCENARIO_EVENTS[s]) if(ev==g.currentEvent)inDeck=false;
            if(!inDeck)evOk=false;
        }
        check("события только из колоды текущего сценария или общей",evOk);

        // Мета сохраняется и влияет на следующий забег.
        Game.Meta m=new Game.Meta();
        m.tickets=17; m.runs=3; m.upgrades[0]=2; m.verbs[0]=true; m.verbs[3]=true;
        m.truth[2]=4; m.keepsake[2]=true; m.chosenKeepsake=2;
        m.lastDeathWagon=14; m.lostFood=2; m.lostMed=1; m.lostBat=20; m.seenWagonType[1]=true;
        Game.Meta m2=Game.Meta.parse(m.serialize());
        check("мета сериализуется и читается без потерь",
            m2.tickets==17&&m2.upgrades[0]==2&&m2.verbs[0]&&m2.truth[2]==4&&m2.chosenKeepsake==2
            &&m2.lastDeathWagon==14&&m2.lostFood==2&&m2.seenWagonType[1]);
        Game g4=new Game(m2,11); g4.startRun();
        check("фонарь дольше из мета-прогресса (батарея старта выше)",g4.battery>=90);
        boolean backpack=false;
        for(Game.Loot l:g4.cur().loot) if(l.kind.equals("backpack"))backpack=true;
        check("след прошлого забега: рюкзак в стартовом вагоне",backpack);

        // Смерть даёт обрывки билета и открывает памятную вещь/фрагменты.
        Game.Meta m3=new Game.Meta();
        Game g5=new Game(m3,13); g5.startRun(); g5.state=Game.PLAY;
        g5.wagonsPassed=6; g5.memories=2; g5.die("тест");
        check("смерть: билеты, памятная вещь, след забега",
            m3.tickets>=10&&m3.keepsake[g5.scenario]&&m3.lastDeathWagon==g5.wagon&&m3.deaths==1);

        // Финал в локомотиве и глубокий выбор при фрагментах правды.
        Game.Meta m4=new Game.Meta(); m4.truth[0]=5;
        Game g6=new Game(m4,17); g6.startRun(); g6.scenario=0; g6.state=Game.PLAY; g6.wagon=1;
        g6.locomotive();
        check("локомотив: выбор финала, глубокий вариант при фрагментах",
            g6.state==Game.EVENT&&g6.currentEvent.b.contains("Назвать правду"));
        g6.chooseEvent(1);
        check("глубокий финал засчитан победой",g6.state==Game.END&&g6.won&&m4.wins==1);

        // Монстр не софтлочит: после поимки отходит, игра продолжается.
        Game g7=new Game(new Game.Meta(),19); g7.startRun(); g7.state=Game.PLAY; g7.enterWagon(g7.wagon);
        g7.hp=100; g7.graceT=0; g7.mWagon=g7.wagon; g7.mLoc=-1; g7.mX=g7.px;
        for(int i=0;i<30;i++)g7.tick(0.1f);
        check("монстр ловит, ранит и отходит (нет вечной блокировки)",
            g7.hp<100&&g7.mWagon>g7.wagon&&g7.state==Game.PLAY);

        // Симуляция забега: случайный игрок не вешает игру, состояния валидны.
        boolean simOk=true;
        for(int seed=0;seed<60;seed++){
            Game g=new Game(new Game.Meta(),seed*31); g.startRun(); g.state=Game.PLAY; g.enterWagon(g.wagon);
            java.util.Random r=new java.util.Random(seed);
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

        // Маскот одинаков во всех сценариях, прогресс пяти историй сохраняется.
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

        System.out.println("\nИТОГО: "+passed+" пройдено, "+failed+" провалено");
        if(failed>0)System.exit(1);
    }
}
