package com.danil.trainhorror;

import java.util.*;

// Чистая логика игры без Android: её тестирует tests/TestMain.java,
// а рисует Render.java (один список команд для телефона и офскрин-рендера).
public class Game {
    public static final int MENU=0, INTRO=1, PLAY=2, EVENT=3, END=4, HELP=5, JOURNAL=6;
    public static final float EXIT_X=880; // дверь выхода из купе справа, всегда видна
    public boolean hasActiveRun=false; // для кнопки «Продолжить» в меню
    public static final int WAGONS=30;
    public static final float[] DOOR_X={170,420,670,880}; // двери купе в коридоре, 0..1000

    // ---------- Мета-прогресс: поезд запоминает героя ----------
    public static class Meta {
        public int tickets=0, runs=0, wins=0, deaths=0;
        public int[] upgrades=new int[4];      // фонарь, тихие шаги, рюкзак, нервы
        public boolean[] verbs=new boolean[5]; // слушать, запирать, дыхание, мел, баррикада
        public int[] truth=new int[5];         // фрагменты правды по сценариям, навсегда
        public boolean[] keepsake=new boolean[5]; // памятная вещь сценария открыта
        public int chosenKeepsake=-1;
        public boolean[] seenWagonType=new boolean[6]; // карта типов вагонов/аномалий
        public int lastDeathWagon=-1, lastDeathScenario=-1;
        public int lostFood=0, lostMed=0, lostBat=0;   // след прошлого забега
        public boolean[] scenarioWin=new boolean[5]; // пройденные истории: путь к вагону 0
        public String serialize(){
            StringBuilder s=new StringBuilder();
            s.append(tickets).append(',').append(runs).append(',').append(wins).append(',').append(deaths);
            for(int v:upgrades)s.append(',').append(v);
            for(boolean b:verbs)s.append(',').append(b?1:0);
            for(int v:truth)s.append(',').append(v);
            for(boolean b:keepsake)s.append(',').append(b?1:0);
            s.append(',').append(chosenKeepsake);
            for(boolean b:seenWagonType)s.append(',').append(b?1:0);
            s.append(',').append(lastDeathWagon).append(',').append(lastDeathScenario)
             .append(',').append(lostFood).append(',').append(lostMed).append(',').append(lostBat);
            for(boolean b:scenarioWin)s.append(',').append(b?1:0);
            return s.toString();
        }
        public static Meta parse(String str){
            Meta m=new Meta(); if(str==null||str.isEmpty())return m;
            try{
                String[] p=str.split(","); int i=0;
                m.tickets=Integer.parseInt(p[i++]); m.runs=Integer.parseInt(p[i++]);
                m.wins=Integer.parseInt(p[i++]); m.deaths=Integer.parseInt(p[i++]);
                for(int k=0;k<4;k++)m.upgrades[k]=Integer.parseInt(p[i++]);
                for(int k=0;k<5;k++)m.verbs[k]=p[i++].equals("1");
                for(int k=0;k<5;k++)m.truth[k]=Integer.parseInt(p[i++]);
                for(int k=0;k<5;k++)m.keepsake[k]=p[i++].equals("1");
                m.chosenKeepsake=Integer.parseInt(p[i++]);
                for(int k=0;k<6;k++)m.seenWagonType[k]=p[i++].equals("1");
                m.lastDeathWagon=Integer.parseInt(p[i++]); m.lastDeathScenario=Integer.parseInt(p[i++]);
                m.lostFood=Integer.parseInt(p[i++]); m.lostMed=Integer.parseInt(p[i++]); m.lostBat=Integer.parseInt(p[i++]);
                for(int k=0;k<5&&i<p.length;k++)m.scenarioWin[k]=p[i++].equals("1");
            }catch(Exception e){ return new Meta(); }
            return m;
        }
    }
    public static final String[] UPGRADE_NAMES={"Фонарь дольше","Тихие шаги","Рюкзак больше","Крепкие нервы"};
    public static final String[] VERB_NAMES={"Слушать через стену","Запирать дверь купе","Держать дыхание","Метки мелом","Баррикада двери"};
    public static final int[] VERB_COST={4,6,5,3,8};
    public static final String[] KEEPSAKE_NAMES={"Жетон друга","Обручальное кольцо","Фотография дочери","Служебный билет","Билет без даты"};

    // ---------- Мир ----------
    public static class Enemy{ public int loc; public float x,hp,maxHp,speed,dmg,atkCd=0,windup=0,flashT=0,staggerT=0; public boolean dead=false;
        public Enemy(int loc,float x,float hp,float sp,float dmg){this.loc=loc;this.x=x;this.hp=hp;maxHp=hp;speed=sp;this.dmg=dmg;} }
    public static class Loot{ public int comp; public float x; public String kind; public boolean taken=false;
        public Loot(int c,float x,String k){comp=c;this.x=x;kind=k;} }
    public static class Wagon{
        public int num; public boolean locked=false, unlocked=false, visited=false, shortcut=false;
        public int anomaly=-1; public List<Enemy> enemies=new ArrayList<>();
        public int type=0, mood=0, light=0;                 // тип/настроение/освещение вагона
        public int[] decor=new int[4];                     // обстановка каждого купе, без повторов
        public int[] sign=new int[4];                      // табличка на двери купе
        public int[] passenger=new int[4];                 // пассажир/аномалия купе
        public int[] doorDamage=new int[4];                // следы и повреждения дверей
        public int[] compAction=new int[4];                // своё взаимодействие купе
        public boolean[] compActionDone=new boolean[4];
        public List<Loot> loot=new ArrayList<>(); public boolean[] compEventDone=new boolean[4];
        public boolean[] chalk=new boolean[4];
        Wagon(int n){num=n;}
    }

    public final Random rnd;
    public Meta meta;
    public int state=MENU;
    public int scenario=0;
    public Map<Integer,Wagon> wagons=new HashMap<>();
    public int wagon=20, comp=-1;           // comp=-1 коридор, иначе 0..3
    public float px=500; public int facing=1;
    public float hp=100, sanity=100, stamina=100, battery=100;
    public int food=1, med=1, ammo=0, keys=0;
    public String weapon=""; public int weaponDmg=8, weaponDur=0; public boolean gun=false;
    public boolean flashlight=true, hidden=false, doorLocked=false, barricaded=false;
    public int memories=0, wagonsPassed=0, startWagon=20, ticketsEarned=0;
    public String message="", banner=""; public float msgT=0, bannerT=0, time=0;
    public Content.Event currentEvent=null; public boolean endingChoice=false, trueEnding=false;
    public String endTitle="", endText=""; public boolean won=false;
    // Монстр: вагон (расстояние до локомотива), локация, x. Медленный, неубиваемый.
    public int mWagon=30, mLoc=-1; public float mX=60, mTimer=0, mEnterT=0, mCheckT=0;
    public boolean mChecked=false, mWarned=false;
    public float noise=0, muzzleT=0, hurtT=0, listenT=0, walkT=0, attackT=0;
    public float destX=-1, blockT=0, dodgeT=0, breathT=0; public boolean destAction=false;
    public boolean moving=false; public float moveT=0; // для плавной анимации ходьбы
    // Обратная связь: всплывающие цифры/тексты, чтобы игрок видел результат каждого действия.
    public static class FloatText{ public float x,y,t=1.15f; public String text; public int color;
        FloatText(float x,float y,String text,int color){this.x=x;this.y=y;this.text=text;this.color=color;} }
    public List<FloatText> floats=new ArrayList<>();
    public void floatText(float x,float y,String text,int color){ floats.add(new FloatText(x,y,text,color)); if(floats.size()>14)floats.remove(0); }
    public boolean pendingAttack=false; public float transitionT=0; public int vibrateMs=0;
    public float displayPx=500; public float eventT=0; public float graceT=0;
    public float hitStopT=0, shakeT=0, turnT=0; public int lastFacing=1;
    public boolean smoking=false; public int smokeNext=-1; public boolean smokeLootDone=false;
    public static class Particle{ public float x,y,vx,vy,t; public int color;
        Particle(float x,float y,float vx,float vy,int c){this.x=x;this.y=y;this.vx=vx;this.vy=vy;t=0.55f;color=c;} }
    public List<Particle> particles=new ArrayList<>();
    public void burst(float x,float y,int color,int n){
        for(int i=0;i<n;i++) particles.add(new Particle(x,y,(rnd.nextFloat()-0.5f)*260,-rnd.nextFloat()*190-30,color));
    } // первые секунды безопасны
    // Анимационные состояния героя: процедурно поверх спрайта, плавно и читаемо.
    public String anim=""; public float animT=0, animDur=1;
    public void setAnim(String kind,float dur){ anim=kind; animT=dur; animDur=dur; } // интерполяция героя и фаза появления события
    public boolean backpackSpawned=false;
    public int lastWagonType=-1;
    public java.util.Set<String> usedEvents=new java.util.HashSet<>(); // события без повторов в забеге
    public int directorPressure=0; // -1 подыгрывает, 0 ровно, +1 давит

    public Game(Meta meta, long seed){ this.meta=meta; rnd=new Random(seed); }

    public Content.Scenario sc(){ return Content.SCENARIOS[scenario]; }
    public Wagon cur(){ return wagons.get(wagon); }
    // Сложность: вагон 1 у локомотива — максимум, вагон 30 — минимум.
    public static float difficulty(int wagonNum){ return (WAGONS+1-wagonNum)/(float)WAGONS; }

    public void startRun(){
        scenario=rnd.nextInt(5);
        wagons.clear(); comp=-1; px=500; facing=1;
        startWagon=2+rnd.nextInt(WAGONS-1); // 2..30, возможен и 20-й, и близкий к локомотиву
        wagon=startWagon; wagonsPassed=0; memories=0; ticketsEarned=0; won=false;
        hp=100; sanity=100; stamina=100;
        battery=70+meta.upgrades[0]*10;
        food=1+meta.upgrades[2]; med=1+(meta.upgrades[2]>1?1:0);
        ammo=0; keys=0; weapon=""; weaponDmg=8; weaponDur=0; gun=false;
        flashlight=true; hidden=false; doorLocked=false; barricaded=false;
        noise=0; backpackSpawned=false; endingChoice=false; lastWagonType=-1; usedEvents.clear(); floats.clear();
        // Памятная вещь: не сила, а стиль/подсказки/шанс события.
        if(meta.chosenKeepsake==scenario){ sanity=100; keys=1; } // своя вещь: ключ-память
        else if(meta.chosenKeepsake>=0){ food+=1; }
        mWagon=Math.min(WAGONS, wagon+6); mLoc=-1; mX=110; mTimer=0; mChecked=false; graceT=10f;
        genWagon(wagon);
        hasActiveRun=true;
        state=INTRO;
    }

    // Режиссёр вагона: оценивает ресурсы, тянет из сценарной колоды.
    public int director(){
        float power=hp/100f+sanity/250f+battery/250f+ammo*0.07f+weaponDmg/60f
                   +food*0.08f+med*0.13f+keys*0.08f+(gun?0.25f:0);
        float target=0.85f+difficulty(wagon)*0.35f;
        directorPressure = power>target+0.35f?1 : power<target-0.35f?-1 : 0;
        return directorPressure;
    }

    public Wagon genWagon(int num){
        if(wagons.containsKey(num)) return wagons.get(num);
        Wagon w=new Wagon(num); wagons.put(num,w);
        // Уникальность: тип вагона не повторяется подряд, купе внутри все разные.
        do{ w.type=rnd.nextInt(Content.WAGON_TYPES.length); }while(w.type==lastWagonType);
        lastWagonType=w.type;
        w.mood=rnd.nextInt(Content.WAGON_MOODS.length);
        w.light=rnd.nextInt(Content.WAGON_LIGHT.length);
        java.util.List<Integer> pool=new java.util.ArrayList<>();
        for(int i=0;i<Content.COMP_DECOR.length;i++)pool.add(i);
        java.util.Collections.shuffle(pool,rnd);
        for(int c=0;c<4;c++){ w.decor[c]=pool.get(c);
            w.sign[c]=(pool.get(c)+c*3)%Content.COMP_SIGNS.length;
            w.passenger[c]=(pool.get(c)+c*5)%Content.COMP_PASSENGER.length;
            w.doorDamage[c]=rnd.nextInt(4); w.compAction[c]=(pool.get(c)+c)%6; }
        float d=difficulty(num);
        int press=director();
        // Аномалия из колоды, чаще ближе к локомотиву.
        if(rnd.nextFloat()<0.25f+d*0.45f){
            w.anomaly=rnd.nextInt(Content.ANOMALIES.length);
            meta.seenWagonType[w.anomaly]=true;
        }
        // Закрытый переход дальше: ключ гарантированно в этом же вагоне.
        w.locked = num>1 && rnd.nextFloat()<0.18f+d*0.30f;
        if(w.locked) w.loot.add(new Loot(rnd.nextInt(4), 250+rnd.nextInt(500), "key"));
        // Служебный переход-сокращалка: память поезда (мета).
        w.shortcut = meta.runs>=2 && rnd.nextFloat()<0.22f;
        // Враги сценария: больше и крепче ближе к локомотиву и при запасе ресурсов.
        int enemies=(int)Math.round(d*3.2f)+ (press>0?1:0) - (press<0&&rnd.nextBoolean()?1:0);
        enemies=Math.max(num>=28?0:1, Math.min(4,enemies));
        if(num==startWagon) enemies=0; // первый вагон безопасен: герой осваивается
        for(int i=0;i<enemies;i++){
            int loc=rnd.nextFloat()<0.45f?-1:rnd.nextInt(4);
            float hpE=20+d*36+(press>0?10:0);
            w.enemies.add(new Enemy(loc, 120+rnd.nextInt(760), hpE, 30+d*34, 5+d*8));
        }
        // Находки: режиссёр подыгрывает при нехватке, но не отменяет запас.
        float lootChance=0.55f+(press<0?0.30f:0)-(press>0?0.18f:0);
        String[] kinds={"battery","food","med","weapon","battery","food"};
        for(int c=0;c<4;c++){
            if(rnd.nextFloat()<lootChance)
                w.loot.add(new Loot(c,200+rnd.nextInt(600),kinds[rnd.nextInt(kinds.length)]));
            if(rnd.nextFloat()<0.16f) // фрагмент воспоминания сценария
                w.loot.add(new Loot(c,300+rnd.nextInt(400),"memory"));
            if(rnd.nextFloat()<0.045f+d*0.03f) // редкий огнестрел/патроны
                w.loot.add(new Loot(c,300+rnd.nextInt(400), gun?"ammo":"gun"));
        }
        // След прошлого забега: свой рюкзак в случайном купе стартового вагона.
        if(num==startWagon && meta.lastDeathWagon>0 && !backpackSpawned){
            w.loot.add(new Loot(rnd.nextInt(4),500,"backpack")); backpackSpawned=true;
        }
        return w;
    }

    // Тамбур-курилка: сейф-зона между вагонами, как в Resident Evil.
    public void enterSmoking(int next){
        smoking=true; smokeNext=next; comp=-1; hidden=false; smokeLootDone=false;
        // Герой входит в курилку через дверь, а не появляется в центре.
        px=(next<wagon)?150:850; displayPx=px; facing=(next<wagon)?1:-1;
        transitionT=0.6f; setAnim("door",0.6f);
        banner("Курилка между вагонами "+wagon+" и "+next+". Здесь безопасно.");
        msg("Передохни. Рассудок и силы восстанавливаются. Забег сохранён.");
        if(rnd.nextFloat()<0.5f&&!smokeLootDone){ smokeLootDone=true;
            String[] finds={"сигареты","зажигалка","записка","патрон"};
            String f=finds[rnd.nextInt(finds.length)];
            if(f.equals("патрон"))ammo++; else if(f.equals("сигареты"))sanity=clamp(sanity+12);
            floatText(500,320,"Нашёл: "+f,0xFFE8B34B);
        }
    }
    public void enterWagon(int num){
        wagon=num; comp=-1; smoking=false; hidden=false; doorLocked=false; barricaded=false; transitionT=0.5f;
        Wagon w=genWagon(num);
        if(!w.visited){ w.visited=true;
            banner("Вагон "+num+" — "+Content.WAGON_TYPES[w.type]+". "+Content.WAGON_MOODS[w.mood]+".");
            if(w.anomaly>=0) msg(Content.ANOMALIES[w.anomaly].name+": "+Content.ANOMALIES[w.anomaly].desc);
            if(rnd.nextFloat()<0.22f) triggerEvent();
        }
    }

    public void triggerEvent(){
        // Колода без повторов внутри забега: сценарные чаще общих.
        java.util.List<Content.Event> scen=new java.util.ArrayList<>(), common=new java.util.ArrayList<>();
        for(Content.Event e:Content.SCENARIO_EVENTS[scenario]) if(!usedEvents.contains(e.title)) scen.add(e);
        for(Content.Event e:Content.COMMON_EVENTS) if(!usedEvents.contains(e.title)) common.add(e);
        java.util.List<Content.Event> fresh;
        if(!scen.isEmpty()&&(common.isEmpty()||rnd.nextFloat()<0.6f)) fresh=scen;
        else if(!common.isEmpty()) fresh=common;
        else { usedEvents.clear(); fresh=new java.util.ArrayList<>(java.util.Arrays.asList(Content.SCENARIO_EVENTS[scenario])); }
        currentEvent=fresh.get(rnd.nextInt(fresh.size()));
        usedEvents.add(currentEvent.title);
        state=EVENT; endingChoice=false; eventT=0.35f;
    }

    public void applyEffect(String code){
        for(String part: code.split(" ")){
            if(part.isEmpty())continue;
            int sign=part.contains("+")?1:-1;
            String[] kv=part.split("[+-]"); int v=Integer.parseInt(kv[1])*sign;
            switch(kv[0]){
                case "hp": hp=clamp(hp+v); break;
                case "san": sanity=clamp(sanity+v); break;
                case "bat": battery=clamp(battery+v); break;
                case "food": food=Math.max(0,food+v); break;
                case "med": med=Math.max(0,med+v); break;
                case "ammo": ammo=Math.max(0,ammo+v); break;
                case "key": keys=Math.max(0,keys+v); break;
                case "noise": noise+=Math.max(0,v); break;
                case "monster": mWagon=Math.max(1,Math.min(WAGONS,mWagon+v)); break;
                case "memory": gainMemory(); break;
                case "ticket": ticketsEarned+=Math.max(0,v); break;
            }
        }
    }
    float clamp(float v){ return Math.max(0,Math.min(100,v)); }

    public void gainMemory(){
        if(memories<5){ msg("Воспоминание: "+sc().memories[memories]); memories++; }
        meta.truth[scenario]=Math.min(5,Math.max(meta.truth[scenario],memories));
        sanity=clamp(sanity-4);
    }

    public void msg(String s){ message=s; msgT=4.5f; }
    public void banner(String s){ banner=s; bannerT=5f; }

    // Шанс, что монстр заглянет под полку. Честный рандом с факторами.
    public float detectionChance(){
        float c=0.16f+difficulty(wagon)*0.22f;
        if(flashlight)c+=0.20f;
        c+=noise*0.05f;
        if(sanity<35)c+=0.12f;
        c-=meta.upgrades[1]*0.04f;              // тихие шаги из воспоминаний
        if(meta.verbs[2])c-=0.10f;              // держать дыхание
        if(breathT>0)c-=0.18f;                  // удержание: не дышать
        if(doorLocked)c-=0.08f;
        if(barricaded)c-=0.15f;
        if(meta.chosenKeepsake==scenario)c-=0.05f;
        return Math.max(0.03f,Math.min(0.85f,c));
    }

    // ---------- Действия игрока ----------
    public void move(int dir,float dt){
        if(state!=PLAY||hidden)return;
        if(dir!=facing){ facing=dir; turnT=0.24f; setAnim("turn",0.24f); }
        float sp=350f*(stamina<15?0.6f:1f);
        px=Math.max(85,Math.min(915,px+dir*sp*dt)); walkT+=dt*(sp/350f); moving=true; moveT=0.18f;
        noise=Math.max(0,noise-dt*0.25f);
    }

    public String actionHint(){
        if(state!=PLAY)return "";
        if(hidden)return "ВЫЛЕЗТИ из-под полки";
        if(comp>=0){
            for(Loot l:cur().loot) if(!l.taken&&l.comp==comp&&Math.abs(l.x-px)<90) return "ВЗЯТЬ: "+lootName(l.kind);
            if(px>EXIT_X-130) return "ВЫЙТИ в коридор →";
            return "Осмотреться";
        }
        for(int i=0;i<4;i++) if(Math.abs(DOOR_X[i]-px)<80)
            return "ВОЙТИ в купе "+(i+1)+(cur().chalk[i]?" (метка мелом)":"");
        if(px>900) return wagon==1?"В ЛОКОМОТИВ":(cur().locked&&!cur().unlocked?"Дверь закрыта. Нужен ключ":"В следующий вагон →");
        if(px<100) return wagon<WAGONS?"← В предыдущий вагон":"Тупик. Дальше только вперёд";
        if(cur().shortcut&&Math.abs(px-500)<70) return "Служебный переход (память поезда)";
        return "Осмотреться";
    }
    public String lootName(String k){
        switch(k){case "battery":return "батарейки";case "food":return "еда";case "med":return "лекарство";
            case "key":return "ключ";case "weapon":return "оружие";case "gun":return "пистолет";
            case "ammo":return "патроны";case "memory":return "фрагмент";
            case "backpack":return "рюкзак";default:return k;}
    }

    public void action(){
        if(state!=PLAY)return;
        if(smoking){
            if(px>780){ int n=smokeNext; enterWagon(n); px=n<wagon||true?120:880; px=120; displayPx=120;
                banner("Вагон "+n+" — "+Content.WAGON_TYPES[cur().type]+"."); return; }
            if(px<220){ smoking=false; px=880; displayPx=880; transitionT=0.5f; setAnim("door",0.5f);
                banner("Обратно в вагон "+wagon+"."); return; }
            setAnim("smoke",0.9f); sanity=clamp(sanity+6); stamina=100;
            floatText(px,300,"Передохнул",0xFF9FD8C9); msg("Сидишь, куришь, слушаешь поезд. Здесь тебя не тронут."); return;
        }
        if(hidden){ hidden=false; setAnim("unhide",0.55f); msg("Ты вылезаешь из-под полки."); return; }
        if(comp>=0){
            for(Loot l:cur().loot) if(!l.taken&&l.comp==comp&&Math.abs(l.x-px)<90){ takeLoot(l); return; }
            if(px>EXIT_X-130){ comp=-1; px=DOOR_X[lastComp]; displayPx=px; doorLocked=false; barricaded=false; transitionT=0.45f; setAnim("door",0.5f); banner("Коридор вагона "+wagon+". Двери купе перед тобой."); return; }
            // Записка сценария при осмотре.
            setAnim("note",0.7f); msg(sc().notes[rnd.nextInt(sc().notes.length)]); sanity=clamp(sanity-2); return;
        }
        if(cur().shortcut&&Math.abs(px-500)<70&&wagon>1){
            msg("Служебный тамбур. Поезд помнит тебя."); wagonsPassed++; enterWagon(wagon-1); px=120; displayPx=120; return;
        }
        if(px>900){
            if(wagon==1){ locomotive(); return; }
            Wagon w=cur();
            if(w.locked&&!w.unlocked){
                if(keys>0){ keys--; w.unlocked=true; msg("Ключ поворачивается. Дальше — хуже."); }
                else { msg("Закрыто. Ключ где-то в этом вагоне."); return; }
            }
            wagonsPassed++; enterSmoking(wagon-1); return;
        }
        if(px<100&&wagon<WAGONS){ enterSmoking(wagon+1); return; }
        for(int i=0;i<4;i++) if(Math.abs(DOOR_X[i]-px)<80){
            comp=i; lastComp=i; px=800; displayPx=800; facing=-1; transitionT=0.45f; setAnim("door",0.5f); banner("Купе "+(i+1)+". Дверь выхода — справа →");
            if(meta.verbs[3])cur().chalk[i]=true;
            if(!cur().compEventDone[i]){ cur().compEventDone[i]=true;
                if(rnd.nextFloat()<0.55f) triggerEvent(); }
            return;
        }
        msg("Коридор. Двери купе перед тобой — тап по двери, чтобы войти.");
    }
    public int lastComp=0;

    void takeLoot(Loot l){
        l.taken=true; vibrateMs=30; setAnim("pickup",0.55f);
        floatText(l.x,430,"+ "+lootName(l.kind),0xFF9FD8C9);
        switch(l.kind){
            case "battery": battery=clamp(battery+45); msg("Батарейки. Фонарь оживает."); break;
            case "food": food++; msg("Еда. Ещё на один вагон хватит."); break;
            case "med": med++; msg("Лекарство. Руки дрожат меньше."); break;
            case "key": keys++; msg("Ключ от перехода. Тяжёлый, как вина."); break;
            case "weapon": {
                String[] ws={"Труба","Топор","Нож","Гаечный ключ"};
                weapon=ws[rnd.nextInt(ws.length)]; weaponDmg=16+rnd.nextInt(14); weaponDur=5+rnd.nextInt(6);
                msg(weapon+". Хватит ненадолго."); break; }
            case "gun": gun=true; ammo+=2+rnd.nextInt(3); msg("Пистолет. Патронов мало. Очень мало."); break;
            case "ammo": ammo+=1+rnd.nextInt(3); msg("Патроны. Считай каждый."); break;
            case "memory": gainMemory(); break;
            case "backpack":
                food+=meta.lostFood; med+=meta.lostMed; battery=clamp(battery+meta.lostBat);
                msg("Твой рюкзак. Записка: «Я погиб у вагона "+meta.lastDeathWagon+". Не повторяй».");
                meta.lostFood=meta.lostMed=meta.lostBat=0; break;
        }
        noise+=0.3f;
    }

    // Тап по врагу: вблизи — удар сразу, издалека — герой заметно идёт к врагу и бьёт, дойдя.
    public void tapEnemy(Enemy e){
        if(state!=PLAY||hidden||e==null||e.dead)return;
        if((e.x>=px?1:-1)!=facing){facing=e.x>=px?1:-1; turnT=0.24f;}
        if(Math.abs(e.x-px)<=150){ destX=-1; pendingAttack=false; attack(); }
        else { pendingAttack=true; destAction=false;
            destX=Math.max(85,Math.min(915,e.x-(e.x>px?95:-95)));
            msg("Идёшь к врагу…"); }
    }
    public void attack(){
        if(state!=PLAY||hidden||stamina<9)return;
        stamina-=9; noise+=1f; attackT=0.38f;
        Enemy best=null; float bd=150;
        for(Enemy e:cur().enemies) if(!e.dead&&e.loc==comp&&Math.abs(e.x-px)<bd){bd=Math.abs(e.x-px);best=e;}
        if(best==null){ floatText(px,300,"ПРОМАХ",0xFFCFC7B8); msg(weapon.isEmpty()?"Ты машешь кулаком в темноту.":"Взмах в пустоту."); return; }
        float dmg=weapon.isEmpty()?10:weaponDmg;
        if(meta.chosenKeepsake==4)dmg+=3; // медиатор: руки точнее
        px=Math.max(85,Math.min(915,px+facing*26)); // подшаг к врагу
        best.hp-=dmg; best.flashT=0.3f; best.staggerT=0.38f; vibrateMs=55;
        hitStopT=0.07f; shakeT=0.22f; burst(best.x,330,0xFFB03030,16); burst(best.x,420,0xFFCFC7B8,8);
        best.x=Math.max(75,Math.min(925,best.x+facing*72));
        floatText(best.x,235,"-"+(int)dmg,0xFFFFD94D);
        if(!weapon.isEmpty()&&--weaponDur<=0){ msg(weapon+" ломается в руках."); weapon=""; weaponDmg=8; }
        if(best.hp<=0){ best.dead=true; sanity=clamp(sanity-5); floatText(best.x,200,"УБИТ",0xFFFF6E64); msg(sc().enemyName+" оседает. Тишина хуже."); }
        else msg("Попадание. Оно не кричит. Оно смотрит.");
    }
    public void shoot(){
        if(state!=PLAY||!gun||ammo<=0||hidden)return;
        ammo--; noise+=3f; muzzleT=0.15f;
        Enemy best=null; float bd=700;
        for(Enemy e:cur().enemies) if(!e.dead&&e.loc==comp&&(e.x-px)*facing>0&&Math.abs(e.x-px)<bd){bd=Math.abs(e.x-px);best=e;}
        if(best!=null){ best.hp-=65; best.flashT=0.3f; best.staggerT=0.35f; vibrateMs=90; hitStopT=0.09f; shakeT=0.3f; burst(best.x,330,0xFFB03030,22); floatText(best.x,235,"-65",0xFFFFD94D); if(best.hp<=0){best.dead=true;floatText(best.x,200,"УБИТ",0xFFFF6E64);msg("Выстрел. Оно падает. Поезд вздрагивает.");} }
        else { floatText(px+facing*160,300,"ПРОМАХ",0xFFCFC7B8); msg("Выстрел в темноту. Монстр услышал."); }
    }
    // Управление нажатиями без свайпов и больших кнопок.
    public void goTo(float x,boolean act){ if(state==PLAY&&!hidden){ pendingAttack=false; destX=Math.max(85,Math.min(915,x)); destAction=act; } }
    public void dodge(int dir){
        if(state!=PLAY||hidden||stamina<10)return;
        stamina-=10; dodgeT=0.45f; destX=-1; pendingAttack=false; setAnim("dodge",0.45f);
        px=Math.max(85,Math.min(915,px+dir*130)); facing=dir; noise+=0.4f;
        msg("Уклонение.");
    }
    public void block(){ if(state==PLAY&&!hidden){ blockT=0.7f; setAnim("block",0.7f); msg("Блок. Держись."); } }
    public void holdBreath(){ if(state==PLAY&&hidden){ breathT=2.2f; msg("Не дышишь. Фонарь качается рядом."); } }
    public boolean enemyHere(){
        if(cur()==null)return false;
        for(Enemy e:cur().enemies) if(!e.dead&&e.loc==comp)return true;
        return false;
    }
    // В каждом купе своё взаимодействие и последствия.
    public static final String[] COMP_ACTIONS={"ОБЫСКАТЬ","ПОГОВОРИТЬ","ЗАГАДКА","ПОМОЧЬ","ПРОВЕРИТЬ","АНОМАЛИЯ"};
    public String compActionLabel(){
        if(comp<0||cur()==null)return "";
        return cur().compActionDone[comp]?"":COMP_ACTIONS[cur().compAction[comp]];
    }
    public void doCompAction(){
        if(state!=PLAY||comp<0||hidden)return;
        Wagon w=cur(); if(w.compActionDone[comp]){ msg("Здесь уже всё сделано."); return; }
        w.compActionDone[comp]=true;
        int kind=w.compAction[comp];
        switch(kind){
            case 0: setAnim("pickup",0.6f);
                if(rnd.nextBoolean()){ food++; floatText(px,300,"+ еда",0xFF9FD8C9); msg("Обыскал купе: нашёл еду под подушкой."); }
                else { battery=clamp(battery+30); floatText(px,300,"+ батарейки",0xFF9FD8C9); msg("Обыскал купе: батарейки в чемодане."); }
                noise+=0.5f; break;
            case 1: setAnim("note",0.7f); sanity=clamp(sanity+8);
                floatText(px,300,"+8 рассудок",0xFF9FD8C9);
                msg("Пассажир: «"+Content.COMP_PASSENGER[w.passenger[comp]]+". А ты — "+sc().hero.toLowerCase()+"»."); break;
            case 2: setAnim("note",0.6f); msg("Загадка купе: что-то здесь не сходится…");
                triggerEvent(); break;
            case 3: setAnim("eat",0.7f);
                if(food>0){ food--; ticketsEarned+=3; sanity=clamp(sanity+10);
                    floatText(px,300,"+3 обрывка билета",0xFFE8B34B);
                    msg("Пассажир просит помощи. Ты отдал еду — он отдал обрывок твоего билета."); }
                else { sanity=clamp(sanity-6); floatText(px,300,"-6 рассудок",0xFFFF6E64);
                    msg("Пассажир просит помощи, а у тебя пусто. Стыдно и холодно."); }
                break;
            case 4: setAnim("pickup",0.6f);
                if(rnd.nextFloat()<0.45f){ hp-=9; hurtT=0.5f; setAnim("hurt",0.5f); vibrateMs=70;
                    floatText(px,280,"-9 ЛОВУШКА",0xFFFF6E64);
                    msg("Ловушка: чемодан падает, стекло режет руку. Шум на весь вагон."); noise+=2f; }
                else { med++; floatText(px,300,"+ лекарство",0xFF9FD8C9);
                    msg("Проверил осторожно: лекарство, а не ловушка."); }
                if(hp<=0)die("Ловушка в купе "+(comp+1)+", вагон "+wagon+"."); break;
            default: // аномалия реагирует на фонарь и шум
                if(flashlight){ sanity=clamp(sanity-10); setAnim("hurt",0.5f);
                    floatText(px,280,"-10 рассудок",0xFFFF6E64);
                    msg("Аномалия вспыхивает от света фонаря. Выключи его здесь."); }
                else { gainMemory(); floatText(px,280,"✦ воспоминание",0xFFE8B34B);
                    msg("В темноте аномалия шепчет правду. Ты запоминаешь."); }
                break;
        }
        vibrateMs=Math.max(vibrateMs,35);
    }
    public void readNote(){
        if(state!=PLAY||comp<0)return; setAnim("note",0.7f);
        msg(sc().notes[rnd.nextInt(sc().notes.length)]); sanity=clamp(sanity-2);
    }
    public void toggleFlashlight(){ if(state==PLAY){ if(!flashlight&&battery<=0){ setAnim("no",0.45f); floatText(px,300,"БАТАРЕЙКИ СЕЛИ",0xFFFF6E64); msg("Фонарь не включается: батарейки сели. Ищи батарейки в купе."); return; } flashlight=!flashlight; msg(flashlight?"Фонарь включён. Тебя видно лучше.":"Темно. Рассудок тает, но ты тише."); } }
    public void hide(){
        if(state!=PLAY)return;
        if(comp<0){ msg("Прятаться можно в купе, под нижней полкой."); return; }
        hidden=!hidden; setAnim(hidden?"hide":"unhide",0.55f);
        msg(hidden?"Ты под полкой. Дыши тихо.":"Ты вылезаешь из-под полки.");
    }
    public void useFood(){ if(state!=PLAY)return;
        if(food<=0){ setAnim("no",0.45f); floatText(px,300,"НЕТ ЕДЫ",0xFFFF6E64); msg("Еды нет. Ищи в купе: обыскать, находки."); vibrateMs=25; return; }
        food--; setAnim("eat",0.7f); floatText(px,300,"+22 здоровье",0xFF7BC47F);hp=clamp(hp+22);sanity=clamp(sanity+6);msg("Ты ешь. Вкус как дома. Почти."); }
    public void useMed(){ if(state!=PLAY)return;
        if(med<=0){ setAnim("no",0.45f); floatText(px,300,"НЕТ ЛЕКАРСТВА",0xFFFF6E64); msg("Лекарства нет. Ищи в купе и у пассажиров."); vibrateMs=25; return; }
        med--; setAnim("med",0.7f); floatText(px,300,"+38 здоровье",0xFF7BC47F);hp=clamp(hp+38);sanity=clamp(sanity+4);msg("Лекарство. Боль отступает на вагон."); }
    // Новые глаголы из журнала проводника.
    public void listen(){
        if(state!=PLAY||!meta.verbs[0])return;
        listenT=3f;
        int near=0; for(Enemy e:cur().enemies) if(!e.dead&&e.loc!=comp)near++;
        msg(near>0?"За стеной: "+near+" × "+sc().enemyName.toLowerCase()+".":"За стеной тихо. Слишком тихо.");
    }
    public void lockDoor(){
        if(state!=PLAY||comp<0||!meta.verbs[1])return;
        doorLocked=!doorLocked; msg(doorLocked?"Дверь купе заперта. Ненадолго поможет.":"Дверь открыта.");
    }
    public void barricade(){
        if(state!=PLAY||comp<0||!meta.verbs[4])return;
        if(food>0||weaponDur>0){ if(weaponDur>0){weaponDur--;} else food--; barricaded=true; msg("Баррикада у двери. Монстру придётся постараться."); }
        else msg("Некчем баррикадировать дверь.");
    }

    public boolean trueEndingUnlocked(){
        int wins=0,truth=0;
        for(int i=0;i<5;i++){ if(meta.scenarioWin[i])wins++; truth+=meta.truth[i]; }
        return wins>=5||truth>=15;
    }
    public void wagonZero(){
        trueEnding=true; endingChoice=true; state=EVENT; eventT=0.35f;
        currentEvent=new Content.Event("Вагон 0",
            "Пять историй — одна жизнь. Твоя. Ветеран, муж, отец, машинист, труп.\nПоезд №7 разрезал твою память, а он — Смерть, Перевозчик, Компостер —\nсобирал твой билет из пяти обрывков. Теперь билет целый. И не пробит.",
            "Пробить свой билет и сойти","Занять место Контролёра","","");
    }
    public void chooseEvent(int idx){
        if(state!=EVENT)return;
        if(trueEnding){ finishTrueEnding(idx); return; }
        if(endingChoice){ finishEnding(idx); return; }
        applyEffect(idx==0?currentEvent.ea:currentEvent.eb);
        currentEvent=null; state=PLAY;
        if(hp<=0) die("Событие в вагоне "+wagon+" оказалось последним.");
    }

    public void locomotive(){
        endingChoice=true; state=EVENT; eventT=0.35f;
        boolean deep=meta.truth[scenario]>=4||memories>=4;
        currentEvent=new Content.Event("Локомотив",
            "Кабина пуста. Тормоз, дверь и правда о тебе — всё здесь.\nФрагментов воспоминаний: "+memories+"/5. Журнал помнит: "+meta.truth[scenario]+"/5.",
            "Принять правду и остановить поезд",
            deep?"Назвать правду вслух (фрагменты собраны)":"Сбежать в снег",
            "",""); // третий выбор — кнопка «Остаться» в интерфейсе события
    }
    public void finishEnding(int idx){
        won=true; state=END;
        boolean deep=meta.truth[scenario]>=4||memories>=4;
        if(idx==0){ endTitle="ПОЕЗД ОСТАНОВЛЕН"; endText=sc().endingAccept; }
        else if(idx==1&&deep){ endTitle="ПРАВДА НАЗВАНА"; endText=sc().endingAccept+"\n\nТы называешь всё вслух, по именам. Поезд останавливается мягко,\nкак будто его наконец отпустили. Журнал проводника закрыт."; }
        else if(idx==1){ endTitle="СНЕГ"; endText=sc().endingEscape; }
        else { endTitle="НОВЫЙ ПРОВОДНИК"; endText=sc().endingStay; }
        settleRun(true);
    }
    public void finishTrueEnding(int idx){
        trueEnding=false; endingChoice=false; won=true; state=END;
        if(idx==0){ endTitle="БИЛЕТ ПРОБИТ"; endText="Компостер щёлкает. Дыра в билете — как рассвет.\nТы сходишь на станции, которой не было на карте.\nПять пассажиров машут тебе из окон. Поезд уходит. Наконец — без тебя."; }
        else if(idx==1){ endTitle="НОВЫЙ КОНТРОЛЁР"; endText="Ты берёшь фонарь перевозчика и связку ключей. Лицо становится тьмой.\nТеперь пассажиры будут звать тебя по-разному и никогда — по имени.\nШаги медленные. Река широкая. Поезд доволен."; }
        else { endTitle="РАСПИСАНИЕ РАЗОРВАНО"; endText="Ты рвёшь расписание на пять частей — по одной на историю.\nПоезд останавливается между станциями, между винами, между жизнями.\nВсе выходят. Даже Контролёр. Особенно Контролёр."; }
        ticketsEarned=25; meta.tickets+=25; meta.wins++; hasActiveRun=false;
    }
    public String where(){ return (comp>=0?"купе "+(comp+1):"коридор")+", вагон "+wagon; }
    public void die(String cause){
        if(state==END)return;
        state=END; won=false; setAnim("death",1.2f); endTitle="ПОЕЗД ИДЁТ ДАЛЬШЕ";
        endText="Причина смерти: "+cause+"\nМесто: "+where()+" из "+WAGONS+".\nНо поезд запомнил тебя: рюкзак, журнал и фрагменты правды остались.";
        meta.lastDeathWagon=wagon; meta.lastDeathScenario=scenario;
        meta.lostFood=Math.min(food,2); meta.lostMed=Math.min(med,1); meta.lostBat=(int)(battery/3);
        settleRun(false);
    }
    void settleRun(boolean win){
        hasActiveRun=false;
        meta.runs++; if(win)meta.wins++; else meta.deaths++;
        meta.keepsake[scenario]=true; // памятная вещь открыта после забега сценария
        if(win)meta.scenarioWin[scenario]=true;
        ticketsEarned+=wagonsPassed+memories*2+(win?20:0);
        meta.tickets+=ticketsEarned;
    }

    // ---------- Тик мира ----------
    public void tick(float dt){
        time+=dt;
        if(msgT>0)msgT-=dt; if(bannerT>0)bannerT-=dt; if(transitionT>0)transitionT-=dt; if(graceT>0)graceT-=dt; if(eventT>0)eventT-=dt; if(animT>0)animT-=dt; if(shakeT>0)shakeT-=dt; if(turnT>0)turnT-=dt;
        displayPx+=(px-displayPx)*Math.min(1f,dt*20f); if(Math.abs(px-displayPx)<0.6f)displayPx=px;
        for(int i=floats.size()-1;i>=0;i--){ FloatText f=floats.get(i); f.t-=dt; f.y-=dt*55; if(f.t<=0)floats.remove(i); }
        if(cur()!=null) for(Enemy e:cur().enemies){ if(e.flashT>0)e.flashT-=dt; if(e.staggerT>0)e.staggerT-=dt; }
        if(moveT>0){moveT-=dt; if(moveT<=0)moving=false;} if(muzzleT>0)muzzleT-=dt; if(hurtT>0)hurtT-=dt; if(listenT>0)listenT-=dt; if(attackT>0)attackT-=dt; if(blockT>0)blockT-=dt; if(dodgeT>0)dodgeT-=dt; if(breathT>0)breathT-=dt;
        for(int i=particles.size()-1;i>=0;i--){ Particle pt=particles.get(i); pt.t-=dt; pt.x+=pt.vx*dt; pt.y+=pt.vy*dt; pt.vy+=520*dt; if(pt.t<=0)particles.remove(i); }
        if(hitStopT>0){ hitStopT-=dt; return; } // короткая остановка кадра при ударе
        if(state!=PLAY)return;
        if(smoking){ sanity=clamp(sanity+dt*2.2f); stamina=Math.min(100,stamina+dt*22f); }
        if(destX>=0&&!hidden){
            float dist=destX-px;
            if(Math.abs(dist)<14){ destX=-1;
                if(pendingAttack){ pendingAttack=false; Enemy near=null; float bd=190;
                    for(Enemy e:cur().enemies) if(!e.dead&&e.loc==comp&&Math.abs(e.x-px)<bd){bd=Math.abs(e.x-px);near=e;}
                    if(near!=null){ facing=near.x>=px?1:-1; attack(); } else floatText(px,300,"Враг ушёл",0xFFCFC7B8);
                } else if(destAction){destAction=false; action();} }
            else move(dist>0?1:-1,dt);
        }
        float d=difficulty(wagon);
        Wagon w=cur();
        // Ресурсы тают: честно и тяжело.
        if(flashlight&&battery>0) battery=Math.max(0,battery-dt*(1.15f-meta.upgrades[0]*0.18f)*(w.anomaly==3?1.8f:1f));
        if(battery<=0)flashlight=false;
        float sanDrain=(flashlight?0.10f:0.55f)+d*0.22f-meta.upgrades[3]*0.05f;
        if(w.anomaly==1)sanDrain*=2f;
        if(hidden)sanDrain+=0.35f;
        sanity=clamp(sanity-dt*Math.max(0.03f,sanDrain));
        if(sanity<=0)hp-=dt*1.6f;
        stamina=Math.min(100,stamina+dt*(w.anomaly==1?7f:13f));
        noise=Math.max(0,noise-dt*0.12f);
        if(hp<=0){ die(sanity<=0?"Рассудок не выдержал ("+where()+"). Темнота и аномалии съели тебя.":"Здоровье кончилось ("+where()+")."); return; }

        // Обычные враги сценария. В курилку не заходят.
        for(Enemy e:w.enemies){ if(smoking)break;
            if(e.dead||e.loc!=comp)continue;
            float dist=e.x-px;
            float sp=e.speed*(w.anomaly==1?0.6f:1f)*(flashlight&&Math.abs(dist)<260?0.55f:1f);
            if(Math.abs(dist)>62) e.x-=Math.signum(dist)*sp*dt;
            e.x=Math.max(75,Math.min(925,e.x));
            e.atkCd-=dt;
            // Узнавание: журнал даёт подсказку перед атакой — замах виден.
            boolean recognized=meta.truth[scenario]>=2||meta.runs>=2;
            if(Math.abs(dist)<=70&&e.atkCd<=0){
                e.windup+=dt;
                float need=recognized?0.95f:0.6f;
                if(e.windup>=need){
                    e.windup=0; e.atkCd=1.45f; float dmg=dodgeT>0?0:(blockT>0?e.dmg*0.25f:e.dmg); hp-=dmg; sanity=clamp(sanity-(dmg>0?3:0)); hurtT=dmg>0?0.45f:0; if(dmg>0)setAnim("hurt",0.45f);
                    if(dmg==0){ floatText(px,270,"УКЛОНЕНИЕ!",0xFF7BC47F); msg("Мимо. Ты успел уйти."); }
                    else { floatText(px,270,"-"+(int)Math.ceil(dmg),0xFFFF6E64); vibrateMs=60;
                        msg(blockT>0?"Блок принял удар. Урон меньше.":sc().enemyName+" бьёт. Больно и обидно."); }
                    if(hp<=0){ die(sc().enemyName+" убил тебя в бою ("+where()+"). Ты видел его замах, но не успел уйти."); return; }
                }
            } else e.windup=Math.max(0,e.windup-dt*2);
        }
        tickMonster(dt,d);
    }

    void tickMonster(float dt,float d){
        if(graceT>0||smoking)return; // старт и курилка безопасны
        float speedBoost=1f+noise*0.18f+(directorPressure>0?0.25f:0);
        if(mWagon!=wagon){
            mTimer+=dt*speedBoost;
            float perWagon=Math.max(4.5f, 11f-d*5f); // медленный, но неотвратимый
            if(mTimer>=perWagon){ mTimer=0; mWagon+=Integer.signum(wagon-mWagon); mLoc=-1; mX=mWagon>wagon?110:890; mChecked=false; }
            return;
        }
        // Монстр в нашем вагоне.
        if(comp<0){
            if(mLoc>=0){ mLoc=-1; mX=DOOR_X[lastComp]; }
            float sp=(52f+d*46f)*speedBoost;
            if(Math.abs(mX-px)>8)mX+=Math.signum(px-mX)*sp*dt;
            if(Math.abs(mX-px)<58) monsterCatch();
        } else {
            if(mLoc==-1){
                float door=DOOR_X[comp];
                if(Math.abs(mX-door)>10)mX+=Math.signum(door-mX)*(52f+d*46f)*speedBoost*dt;
                else{
                    mEnterT+=dt*(barricaded?0.4f:1f)*(doorLocked?0.6f:1f);
                    if(!mWarned){ mWarned=true; msg("Он у двери купе. Фонарь качается. Прячься под полку!"); }
                    if(mEnterT>2.6f){ mLoc=comp; mX=500; mEnterT=0; mWarned=false; mChecked=false; mCheckT=0; }
                }
            } else if(mLoc==comp){
                if(hidden){
                    mCheckT+=dt;
                    if(mCheckT>1.6f&&!mChecked){
                        mChecked=true;
                        if(rnd.nextFloat()<detectionChance()){ monsterCatch(); return; }
                        msg("Тьма наклоняется над полкой… и уходит. Ты научился дышать тихо.");
                        mLoc=-1; mX=DOOR_X[comp]; mWagon=Math.min(WAGONS,wagon+1); mTimer=0;
                    }
                } else {
                    float sp=(58f+d*48f)*speedBoost;
                    if(Math.abs(mX-px)>8)mX+=Math.signum(px-mX)*sp*dt;
                    if(Math.abs(mX-px)<58) monsterCatch();
                }
            } else { mLoc=-1; mX=DOOR_X[lastComp]; }
        }
    }
    void monsterCatch(){
        hp-=26; sanity=clamp(sanity-15); hurtT=0.7f; hidden=false; vibrateMs=120; setAnim("hurt",0.6f); floatText(px,250,"-26 ОН НАШЁЛ ТЕБЯ",0xFFFF6E64);
        msg("Он нашёл тебя. Больно и холодно, как речная вода. Он отходит — пока что.");
        mWagon=Math.min(WAGONS,wagon+2); mLoc=-1; mX=110; mTimer=0; mChecked=false;
        if(hp<=0)die("Контролёр нашёл тебя ("+where()+") и пробил билет. От него надо прятаться под полку или уходить в другой вагон.");
    }
    public int monsterDistance(){ return Math.abs(mWagon-wagon); }
    public void clearMoving(){ moving=false; }
}
