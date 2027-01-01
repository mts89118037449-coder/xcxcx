package com.danil.trainhorror;

import java.nio.charset.StandardCharsets;
import java.util.*;

// Чистая логика игры без Android: её тестирует tests/TestMain.java и tools/BotTest.java,
// а рисует Render.java (единый список команд для телефона и офскрин-рендера).
public class Game {
    public static final int MENU=0, INTRO=1, PLAY=2, EVENT=3, END=4, HELP=5, JOURNAL=6, PAUSE=7, NOTE=8;
    public static final float EXIT_X=880f; // дверь выхода из купе справа, всегда видна
    public static final int WAGONS=30;
    // Центры 4 одинаковых реальных дверей bg_corridor.png (между дверями сплошные стены ~143px).
    public static final float[] DOOR_X={165f,385f,605f,825f};
    public static final float SHORTCUT_X=495f; // служебный переход ровно между купе 2 и 3
    public static final float MIN_PX=75f, MAX_PX=925f;

    // Состояния Контролёра: редкое напряжённое событие с честным предупреждением и кулдауном.
    public static final int M_COOLDOWN=0, M_WARNING=1, M_ENTER=2, M_STALK=3, M_SEARCH=4, M_WINDUP=5, M_PUNCH=6, M_LEAVE=7;
    // Состояния врагов: полноценная анимационная машина с видимыми переходами.
    public static final int E_APPEAR=0, E_IDLE=1, E_ALERT=2, E_WALK=3, E_SEARCH=4, E_WINDUP=5, E_STRIKE=6, E_MISS=7, E_STAGGER=8, E_DEATH=9;

    public boolean hasActiveRun=false;
    public boolean saveDirty=false;
    public boolean instantTransitions=false; // true для быстрых юнит-тестов без ожидания анимации двери

    // ---------- Мета-прогресс и настройки ----------
    public static class Meta {
        public int tickets=0, runs=0, wins=0, deaths=0;
        public int[] upgrades=new int[4];      // фонарь, тихие шаги, рюкзак, нервы
        public boolean[] verbs=new boolean[5]; // слушать, запирать, дыхание, мел, баррикада
        public int[] truth=new int[5];         // фрагменты правды по сценариям, навсегда
        public boolean[] keepsake=new boolean[5];
        public int chosenKeepsake=-1;
        public boolean[] seenWagonType=new boolean[6];
        public int lastDeathWagon=-1, lastDeathScenario=-1;
        public int lostFood=0, lostMed=0, lostBat=0;
        public boolean[] scenarioWin=new boolean[5];
        public boolean muted=false;
        public boolean vibrate=true;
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
            s.append(',').append(muted?1:0).append(',').append(vibrate?1:0);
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
                if(i<p.length) m.muted=p[i++].equals("1");
                if(i<p.length) m.vibrate=p[i++].equals("1");
                m.tickets=Math.max(0,m.tickets); m.runs=Math.max(0,m.runs);
                m.wins=Math.max(0,m.wins); m.deaths=Math.max(0,m.deaths);
                for(int k=0;k<4;k++) m.upgrades[k]=Math.max(0,Math.min(3,m.upgrades[k]));
                for(int k=0;k<5;k++) m.truth[k]=Math.max(0,Math.min(5,m.truth[k]));
                m.chosenKeepsake=Math.max(-1,Math.min(4,m.chosenKeepsake));
                m.lastDeathWagon=Math.max(-1,Math.min(WAGONS,m.lastDeathWagon));
                m.lostFood=Math.max(0,m.lostFood); m.lostMed=Math.max(0,m.lostMed); m.lostBat=Math.max(0,m.lostBat);
            }catch(Exception e){ return new Meta(); }
            return m;
        }
    }
    public static final String[] UPGRADE_NAMES={"Фонарь дольше","Тихие шаги","Рюкзак больше","Крепкие нервы"};
    public static final String[] VERB_NAMES={"Слушать через стену","Запирать дверь купе","Держать дыхание","Метки мелом","Баррикада двери"};
    public static final int[] VERB_COST={4,6,5,3,8};
    public static final String[] KEEPSAKE_NAMES={"Жетон друга","Обручальное кольцо","Фотография дочери","Служебный билет","Билет без даты"};
    public static final String[] KEEPSAKE_BONUS={
        "+3 урона в ближнем бою",
        "+4 рассудка от воспоминаний",
        "−25% потери рассудка в темноте",
        "Фонарь сильнее замедляет врагов",
        "Служебные переходы чаще"
    };

    // ---------- Мир ----------
    public static class Enemy{
        public int loc;
        public float x,hp,maxHp,speed,dmg,atkCd=0,windup=0,flashT=0,staggerT=0;
        public float vx=0, deathT=0, lungeT=0;
        public boolean dead=false;
        public int animState=E_APPEAR;
        public int facing=-1;
        public float stateT=0.65f, walkPhase=0f, noticeT=0f;
        public Enemy(int loc,float x,float hp,float sp,float dmg){
            this.loc=loc;this.x=x;this.hp=hp;maxHp=hp;speed=sp;this.dmg=dmg;
        }
    }
    public static class Loot{
        public int comp; public float x; public String kind; public boolean taken=false;
        public Loot(int c,float x,String k){comp=c;this.x=x;kind=k;}
    }
    public static class Wagon{
        public int num; public boolean locked=false, unlocked=false, visited=false, shortcut=false;
        public int anomaly=-1; public List<Enemy> enemies=new ArrayList<>();
        public int type=0, mood=0, light=0;
        public int[] decor=new int[4];
        public int[] sign=new int[4];
        public int[] passenger=new int[4];
        public int[] doorDamage=new int[4];
        public int[] compAction=new int[4];
        public boolean[] compActionDone=new boolean[4];
        public List<Loot> loot=new ArrayList<>();
        public boolean[] compEventDone=new boolean[4];
        public boolean[] chalk=new boolean[4];
        Wagon(int n){num=n;}
    }
    public static class FloatText{
        public float x,y,t=1.25f,maxT=1.25f; public String text; public int color;
        FloatText(float x,float y,String text,int color){this.x=x;this.y=y;this.text=text;this.color=color;}
    }
    public static class Particle{
        public float x,y,vx,vy,t,maxT,size=4f; public int color;
        Particle(float x,float y,float vx,float vy,int c){this(x,y,vx,vy,c,0.55f,4f);}
        Particle(float x,float y,float vx,float vy,int c,float life,float sz){
            this.x=x;this.y=y;this.vx=vx;this.vy=vy;this.t=life;this.maxT=life;this.color=c;this.size=sz;
        }
    }
    public static class Ripple{
        public float x,y,t=0.32f,maxT=0.32f; public int color;
        Ripple(float x,float y,int color){this.x=x;this.y=y;this.color=color;}
    }
    public static class FlyingIcon{
        public float sx,sy,ex,ey,t=0f,dur=0.55f; public String kind;
        FlyingIcon(float sx,float sy,float ex,float ey,String kind){
            this.sx=sx;this.sy=sy;this.ex=ex;this.ey=ey;this.kind=kind;
        }
    }

    public final Random rnd;
    public Meta meta;
    public int state=MENU, prevState=MENU;
    public int scenario=0;
    public Map<Integer,Wagon> wagons=new HashMap<>();
    public int wagon=20, comp=-1;           // comp=-1 коридор, иначе 0..3
    public float px=500; public int facing=1;
    public float hp=100, sanity=100, stamina=100, battery=85;
    public float dispHp=100, ghostHp=100, dispSanity=100, dispBattery=85, dispStamina=100;
    public int food=1, med=1, batteries=1, ammo=0, keys=0;
    public String weapon=""; public int weaponDmg=8, weaponDur=0; public boolean gun=false;
    public boolean flashlight=true, hidden=false, doorLocked=false, barricaded=false;
    public int memories=0, wagonsPassed=0, startWagon=20, ticketsEarned=0;
    public String message="", banner=""; public float msgT=0, bannerT=0, time=0;
    public Content.Event currentEvent=null; public boolean endingChoice=false, trueEnding=false;
    public String endTitle="", endText=""; public boolean won=false;

    // Контролёр: редкое напряжённое событие с предупреждением фонаря и честным кулдауном.
    public int mWagon=30, mLoc=-1;
    public float mX=60, mTimer=0, mEnterT=0, mCheckT=0;
    public boolean mChecked=false, mWarned=false, mLeaving=false;
    public int mState=M_COOLDOWN, mAppearances=0, mFacing=-1, mDodgeCount=0;
    public float mCooldown=52f, mStateT=0f, mWarnDur=9.0f, mWalkPhase=0f, lastWarnLeadSec=0f;

    public float noise=0, muzzleT=0, muzzleX=0, muzzleHitX=0, hurtT=0, listenT=0, walkT=0, attackT=0;
    public float attackOffsetX=0f; // подшаг -> удар -> возврат (герой не телепортируется!)
    public float destX=-1, blockT=0, dodgeT=0, dodgeCd=0, breathT=0; public boolean destAction=false;
    public boolean moving=false; public float moveT=0;
    public float vx=0, visualTilt=0, stepDustT=0, stepSfxT=0;
    public int dodgeDir=1; public float dodgeGhostX=500;

    // Сцены дверей и аномалий
    public float doorOpenT=0; public int doorOpenIdx=-1; public String transitionLabel="";
    public float doorAnimT=0f, doorAnimDur=0.42f; public int doorAnimKind=-1, doorAnimTarget=0;
    public float lockedRattleT=0f; public int lockedRattleIdx=-1;
    public float anomalyPulseT=0f, anomalyDoorT=0f; public int anomalyDoorIdx=-1;

    // Анимации UI, записок-свитков и переходов
    public float screenFlashT=0; public int screenFlashColor=0xFFFFFFFF;
    public float screenAnimT=0.3f, hintAnimT=0f; public String lastObj="";
    public float noteAnim=0f; public boolean noteClosing=false;
    public String noteTitle="", noteBody="";
    public String pressedId=null;
    public int pressedBtnStyle=0;

    public List<FloatText> floats=new ArrayList<>();
    public List<Particle> particles=new ArrayList<>();
    public List<Ripple> ripples=new ArrayList<>();
    public List<FlyingIcon> flyingIcons=new ArrayList<>();
    public List<String> sounds=new ArrayList<>();

    public void floatText(float x,float y,String text,int color){
        floats.add(new FloatText(x,y,text,color)); if(floats.size()>14)floats.remove(0);
    }
    public void burst(float x,float y,int color,int n){
        for(int i=0;i<n;i++) particles.add(new Particle(x,y,(rnd.nextFloat()-0.5f)*260,-rnd.nextFloat()*190-30,color,0.55f,3.5f+rnd.nextFloat()*2.5f));
        if(particles.size()>95) particles.subList(0,particles.size()-95).clear();
    }
    public void addRipple(float x,float y,int color){
        ripples.add(new Ripple(x,y,color)); if(ripples.size()>8)ripples.remove(0);
    }
    public void sfx(String id){
        if(id!=null&&!id.isEmpty()&&sounds.size()<16) sounds.add(id);
    }
    public boolean pendingAttack=false; public float transitionT=0; public int vibrateMs=0;
    public float displayPx=500; public float eventT=0; public float graceT=0;
    public float hitStopT=0, shakeT=0, turnT=0; public int lastFacing=1;
    // Курилка-сейф-зона: назад всегда слева (больший номер), вперёд — всегда справа (меньший).
    public boolean smoking=false; public int smokeNext=-1, smokeLeftWagon=0, smokeRightWagon=0;
    public boolean smokeLootDone=false, smokeRested=false;
    public String anim=""; public float animT=0, animDur=1;
    public void setAnim(String kind,float dur){ anim=kind; animT=dur; animDur=Math.max(0.01f,dur); }
    public boolean backpackSpawned=false;
    public int lastWagonType=-1;
    public Set<String> usedEvents=new HashSet<>();
    public Set<String> usedNotes=new HashSet<>();
    public int delayKind=0, delayWagons=0;
    public int directorPressure=0;
    public int lastComp=0;

    public Game(Meta meta, long seed){ this.meta=meta; rnd=new Random(seed); }

    public Content.Scenario sc(){ return Content.SCENARIOS[scenario]; }
    public Wagon cur(){ return wagons.get(wagon); }
    public static float difficulty(int wagonNum){ return (WAGONS+1-wagonNum)/(float)WAGONS; }

    public void setState(int next){
        if(state!=next){
            state=next;
            screenAnimT=0.28f;
        }
    }

    public void startRun(){
        scenario=rnd.nextInt(5);
        wagons.clear(); comp=-1; px=500; displayPx=500; facing=1; lastFacing=1;
        vx=0; visualTilt=0; moving=false; moveT=0; destX=-1; pendingAttack=false;
        startWagon=2+rnd.nextInt(WAGONS-1); // 2..30
        wagon=startWagon; wagonsPassed=0; memories=0; ticketsEarned=0; won=false;
        hp=100; sanity=100; stamina=100;
        battery=85+meta.upgrades[0]*5;
        if(battery>100) battery=100;
        dispHp=hp; ghostHp=hp; dispSanity=sanity; dispBattery=battery; dispStamina=stamina;
        food=1+meta.upgrades[2]; med=1+(meta.upgrades[2]>1?1:0);
        batteries=1+(meta.upgrades[2]>0?1:0);
        ammo=0; keys=0; weapon=""; weaponDmg=8; weaponDur=0; gun=false;
        flashlight=true; hidden=false; doorLocked=false; barricaded=false;
        smoking=false; smokeNext=-1; smokeLeftWagon=0; smokeRightWagon=0; smokeLootDone=false; smokeRested=false;
        noise=0; backpackSpawned=false; endingChoice=false; trueEnding=false; lastWagonType=-1;
        usedEvents.clear(); usedNotes.clear(); delayKind=0; delayWagons=0; dodgeCd=0f;
        floats.clear(); particles.clear(); ripples.clear(); flyingIcons.clear(); sounds.clear();
        doorOpenT=0; doorOpenIdx=-1; doorAnimT=0; doorAnimKind=-1; lockedRattleT=0; lockedRattleIdx=-1;
        transitionLabel=""; screenFlashT=0; attackOffsetX=0;
        noteAnim=0; noteClosing=false; noteTitle=""; noteBody="";
        mWagon=Math.min(WAGONS, wagon+6); mLoc=-1; mX=110; mTimer=0; mEnterT=0; mCheckT=0;
        mChecked=false; mWarned=false; mLeaving=false; mFacing=-1; mDodgeCount=0;
        mState=M_COOLDOWN; mCooldown=52f; mStateT=0f; mWarnDur=9.0f; mWalkPhase=0f; mAppearances=0; lastWarnLeadSec=0f;
        graceT=12f;
        if(meta.chosenKeepsake==scenario){ sanity=100; keys=1; }
        else if(meta.chosenKeepsake>=0){ food+=1; }
        genWagon(wagon);
        hasActiveRun=true; saveDirty=true;
        setState(INTRO);
        sfx("horn");
    }

    public int director(){
        float power=hp/100f+sanity/250f+battery/250f+batteries*0.10f+ammo*0.07f+weaponDmg/60f
                   +food*0.08f+med*0.13f+keys*0.08f+(gun?0.25f:0);
        float target=0.85f+difficulty(wagon)*0.35f;
        directorPressure = power>target+0.35f?1 : power<target-0.35f?-1 : 0;
        return directorPressure;
    }

    public Wagon genWagon(int num){
        if(wagons.containsKey(num)) return wagons.get(num);
        Wagon w=new Wagon(num); wagons.put(num,w);
        do{ w.type=rnd.nextInt(Content.WAGON_TYPES.length); }while(w.type==lastWagonType);
        lastWagonType=w.type;
        w.mood=rnd.nextInt(Content.WAGON_MOODS.length);
        w.light=rnd.nextInt(Content.WAGON_LIGHT.length);
        List<Integer> pool=new ArrayList<>();
        for(int i=0;i<Content.COMP_DECOR.length;i++)pool.add(i);
        Collections.shuffle(pool,rnd);
        for(int c=0;c<4;c++){
            w.decor[c]=pool.get(c);
            w.sign[c]=(pool.get(c)+c*3)%Content.COMP_SIGNS.length;
            w.passenger[c]=(pool.get(c)+c*5)%Content.COMP_PASSENGER.length;
            w.doorDamage[c]=rnd.nextInt(4);
            w.compAction[c]=(pool.get(c)+c)%6;
        }
        float d=difficulty(num);
        int press=director();
        if(rnd.nextFloat()<0.25f+d*0.45f){
            w.anomaly=rnd.nextInt(Content.ANOMALIES.length);
            meta.seenWagonType[w.anomaly]=true;
        }
        w.locked = num>1 && rnd.nextFloat()<0.18f+d*0.28f;
        if(w.locked) w.loot.add(new Loot(rnd.nextInt(4), 250+rnd.nextInt(480), "key"));
        float scChance=meta.chosenKeepsake==4?0.42f:0.22f;
        w.shortcut = (meta.runs>=2 || meta.chosenKeepsake==4) && rnd.nextFloat()<scChance;
        int enemies=(int)Math.round(d*2.8f)+(press>0?1:0)-(press<0&&rnd.nextBoolean()?1:0);
        enemies=Math.max(num>=28?0:1, Math.min(3,enemies));
        if(num==startWagon) enemies=0;
        for(int i=0;i<enemies;i++){
            int loc=rnd.nextFloat()<0.45f?-1:rnd.nextInt(4);
            float hpE=26+d*38+(press>0?8:0);
            float ex=180+rnd.nextInt(620);
            for(Enemy prev:w.enemies) if(prev.loc==loc&&Math.abs(prev.x-ex)<68) ex=Math.min(880,ex+80);
            Enemy en=new Enemy(loc, ex, hpE, 48+d*42, 10+d*11);
            en.animState=E_APPEAR; en.stateT=0.65f; en.facing=ex>px?-1:1;
            w.enemies.add(en);
        }
        float lootChance=0.45f+(press<0?0.24f:0)-(press>0?0.14f:0);
        String[] kinds={"battery","food","med","weapon","battery","food"};
        for(int c=0;c<4;c++){
            if(rnd.nextFloat()<lootChance)
                w.loot.add(new Loot(c,220+rnd.nextInt(520),kinds[rnd.nextInt(kinds.length)]));
            if(rnd.nextFloat()<0.16f)
                w.loot.add(new Loot(c,300+rnd.nextInt(420),"memory"));
            if(rnd.nextFloat()<0.055f+d*0.03f)
                w.loot.add(new Loot(c,300+rnd.nextInt(420), gun?"ammo":"gun"));
        }
        if(w.anomaly==2){
            w.loot.add(new Loot(rnd.nextInt(4), 380+rnd.nextInt(320), rnd.nextBoolean()?"med":"battery"));
        }
        if(num==startWagon && meta.lastDeathWagon>0 && !backpackSpawned){
            w.loot.add(new Loot(rnd.nextInt(4),500,"backpack")); backpackSpawned=true;
        }
        return w;
    }

    private void ensureLockedKey(Wagon w) {
        if (w == null || !w.locked || w.unlocked || keys != 0) return;
        for (Loot l : w.loot) {
            if (!l.taken && "key".equals(l.kind)) return;
        }
        w.loot.add(new Loot(rnd.nextInt(4), 320 + rnd.nextInt(360), "key"));
    }

    // Курилка-сейф-зона: сбрасывает преследование и тревогу Контролёра.
    public void enterSmoking(int next){
        int from=wagon;
        smokeLeftWagon=Math.max(from,next);
        smokeRightWagon=Math.min(from,next);
        smokeNext=next;
        smoking=true; comp=-1; hidden=false; smokeLootDone=false; smokeRested=false;
        destX=-1; pendingAttack=false; vx=0;
        if(mState!=M_COOLDOWN){ mState=M_COOLDOWN; mCooldown=Math.max(mCooldown,45f); mLoc=-1; mLeaving=false; }
        boolean forward=(next<from);
        px=forward?135f:865f; displayPx=px; facing=forward?1:-1;
        transitionT=0.52f; transitionLabel="КУРИЛКА · "+smokeLeftWagon+" - "+smokeRightWagon;
        setAnim("door",0.52f); sfx("door"); saveDirty=true;
        banner("Курилка между вагонами "+smokeLeftWagon+" и "+smokeRightWagon+". Безопасно.");
        msg("Передохни: здесь не тронут. Забег сохранён.");
        if(rnd.nextFloat()<0.28f&&!smokeLootDone){
            smokeLootDone=true;
            String[] finds={"сигареты","зажигалка","записка","патрон"};
            String f=finds[rnd.nextInt(finds.length)];
            switch(f){
                case "патрон": ammo++; floatText(650,410,"Нашёл: патрон (+1)",0xFFE8B34B); break;
                case "сигареты": sanity=clamp(sanity+12); floatText(650,410,"Нашёл: сигареты (+12 расс.)",0xFFE8B34B); break;
                case "зажигалка": batteries++; floatText(650,410,"Нашёл: батарейка (+1 в запас)",0xFFE8B34B); break;
                case "записка":
                    ticketsEarned++;
                    floatText(650,410,"Нашёл: записка (+1 билет)",0xFFE8B34B);
                    msg("На пепельнице лежит записка. Нажми «ЖУРНАЛ» или осмотрись.");
                    break;
            }
        }
    }

    public void enterWagon(int num){
        num=Math.max(1,Math.min(WAGONS,num));
        wagon=num; comp=-1; smoking=false; hidden=false; doorLocked=false; barricaded=false;
        mLeaving=false; mEnterT=0; mCheckT=0; mWarned=false;
        transitionT=0.48f; transitionLabel="ВАГОН "+num;
        Wagon w=genWagon(num);
        ensureLockedKey(w);
        // Сброс появления врагов при входе в новый вагон.
        for(Enemy e:w.enemies) if(!e.dead&&e.loc==-1){ e.animState=E_APPEAR; e.stateT=0.65f; }
        if(w.anomaly>=0){ anomalyPulseT=2.2f; if(w.anomaly==0||w.anomaly==4){ anomalyDoorIdx=rnd.nextInt(4); anomalyDoorT=1.4f; } }
        saveDirty=true;
        if(!w.visited){
            w.visited=true;
            if(num==1) sfx("horn");
            banner("Вагон "+num+" — "+Content.WAGON_TYPES[w.type]+". "+Content.WAGON_MOODS[w.mood]+".");
            if(delayWagons>0&&--delayWagons==0){
                if(delayKind>0){
                    if(rnd.nextBoolean()) med++; else food++;
                    sanity=clamp(sanity+10);
                    floatText(px,255,"ЭХО ДОБРА (+10 РАСС)",0xFF7CE08A);
                    msg(Content.DELAYED_GOOD[scenario]);
                } else if(delayKind<0){
                    sanity=clamp(sanity-10); noise+=1.5f; mCooldown=Math.max(0,mCooldown-8f);
                    floatText(px,255,"ЭХО ВИНЫ (-10 РАСС)",0xFFFF6E64);
                    msg(Content.DELAYED_BAD[scenario]);
                }
                delayKind=0;
            }
            if(w.anomaly>=0){
                msg(Content.ANOMALIES[w.anomaly].name+": "+Content.ANOMALIES[w.anomaly].desc);
                if(w.anomaly==5){ sanity=clamp(sanity-3); floatText(px,270,"-3 дежавю",0xFF9B7BD4); }
            }
            if(rnd.nextFloat()<0.16f) triggerEvent();
        }
    }

    public void triggerEvent(){
        List<Content.Event> scen=new ArrayList<>(), common=new ArrayList<>();
        for(Content.Event e:Content.SCENARIO_EVENTS[scenario]) if(!usedEvents.contains(e.title)) scen.add(e);
        for(Content.Event e:Content.COMMON_EVENTS) if(!usedEvents.contains(e.title)) common.add(e);
        List<Content.Event> fresh;
        if(!scen.isEmpty()&&(common.isEmpty()||rnd.nextFloat()<0.6f)) fresh=scen;
        else if(!common.isEmpty()) fresh=common;
        else { msg("В вагоне стоит тяжёлая тишина. Кажется, ты уже знаешь этот сон."); return; }
        currentEvent=fresh.get(rnd.nextInt(fresh.size()));
        usedEvents.add(currentEvent.title);
        setState(EVENT); endingChoice=false; trueEnding=false; eventT=0.32f;
        sfx("scroll");
    }

    public void applyEffect(String code){
        if(code==null||code.isEmpty())return;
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
                case "monster":
                    if(v<0) mCooldown=Math.max(0,mCooldown-12f);
                    else mCooldown+=12f;
                    mWagon=Math.max(1,Math.min(WAGONS,mWagon+v));
                    break;
                case "memory": gainMemory(); break;
                case "ticket": ticketsEarned+=Math.max(0,v); break;
                case "delay":
                    delayKind=v>0?1:-1;
                    delayWagons=2+rnd.nextInt(2);
                    break;
            }
        }
    }
    float clamp(float v){ return Math.max(0,Math.min(100,v)); }

    public void gainMemory(){
        if(memories<5){ msg("Воспоминание: "+sc().memories[memories]); memories++; }
        meta.truth[scenario]=Math.min(5,Math.max(meta.truth[scenario],memories));
        float delta=meta.chosenKeepsake==1?0f:-4f;
        if(meta.chosenKeepsake==1) floatText(px,255,"Кольцо: +4 расс.",0xFFF2B8C6);
        sanity=clamp(sanity+delta);
    }

    public void msg(String s){ message=s; msgT=4.5f; }
    public void banner(String s){ banner=s; bannerT=4.6f; }

    // Уровень тревожного мерцания фонаря от приближения Контролёра (0..1).
    // Отличается от медленного угасания севшей батарейки!
    public float monsterWarningLevel(){
        if(mState==M_COOLDOWN||smoking||wagon==startWagon) return 0f;
        if(mState==M_WARNING) return 0.28f+0.72f*(1f-Math.max(0f,mStateT)/Math.max(1f,mWarnDur));
        if(mState==M_LEAVE) return 0.30f;
        return mState==M_PUNCH?1.0f:0.90f;
    }

    // Шанс обнаружения под полкой: свет/шум резко повышают, выключенный фонарь и задержка дыхания — резко снижают.
    public float detectionChance(){
        float c=0.14f+difficulty(wagon)*0.20f;
        if(flashlight&&battery>0) c+=0.26f;
        c+=noise*0.06f;
        if(sanity<35) c+=0.12f;
        c-=meta.upgrades[1]*0.04f;
        if(meta.verbs[2]) c-=0.10f;
        if(breathT>0) c-=0.20f;
        if(doorLocked) c-=0.08f;
        if(barricaded) c-=0.15f;
        if(meta.chosenKeepsake==scenario) c-=0.05f;
        if(!(flashlight&&battery>0)&&breathT>0) c*=0.45f; // темно + не дышишь = почти незаметен
        return Math.max(0.02f,Math.min(0.85f,c));
    }

    // ---------- Свиток записки ----------
    public void openNote(String title, String body){
        if(state==NOTE) return;
        prevState=state;
        noteTitle=title;
        noteBody=body;
        noteAnim=0f;
        noteClosing=false;
        setState(NOTE);
        sfx("scroll");
        setAnim("note",0.5f);
    }
    public void closeNote(){
        if(state==NOTE&&!noteClosing){
            noteClosing=true;
            sfx("scroll");
        }
    }

    // ---------- Пауза / настройки ----------
    public void togglePause(){
        if(state==PLAY){ prevState=PLAY; setState(PAUSE); sfx("ui"); saveDirty=true; }
        else if(state==PAUSE){ setState(PLAY); sfx("ui"); }
    }

    // ---------- Действия игрока ----------
    public void move(int dir,float dt){
        if(state!=PLAY||hidden||doorAnimT>0||dir==0)return;
        if(dir!=facing){
            lastFacing=facing; facing=dir; turnT=0.22f; setAnim("turn",0.22f);
            burst(px,636,0xFFC8B89A,3);
        }
        float targetSp=350f*(stamina<15?0.62f:1f);
        float nextPx=px+dir*targetSp*dt;
        if(!smoking&&dodgeT<=0&&cur()!=null){
            for(Enemy e:cur().enemies){
                if(!e.dead&&e.loc==comp&&e.staggerT<=0){
                    float d=e.x-px;
                    if(d*dir>0&&Math.abs(d)<60f){
                        float wall=e.x-dir*48f;
                        if((dir>0&&nextPx>wall)||(dir<0&&nextPx<wall)){
                            nextPx=wall; targetSp=0f;
                        }
                    }
                }
            }
        }
        float desiredVx=dir*targetSp;
        vx+=(desiredVx-vx)*Math.min(1f,dt*14f);
        px=Math.max(MIN_PX,Math.min(MAX_PX,nextPx));
        walkT+=dt*(targetSp/350f);
        moving=true; moveT=0.18f;
        visualTilt+=(dir*1f-visualTilt)*Math.min(1f,dt*12f);
        Wagon w=cur();
        float silenceMul=(w!=null&&w.anomaly==0)?0.6f:1f;
        noise=Math.max(0,noise-dt*0.25f*silenceMul);
        if(w!=null&&w.anomaly==4) noise+=dt*0.45f;
        stepDustT-=dt;
        if(stepDustT<=0){ stepDustT=0.24f; particles.add(new Particle(px-dir*12,636,-dir*38,-22-rnd.nextFloat()*18,0x88CFC7B8,0.38f,3.2f)); }
        stepSfxT-=dt;
        if(stepSfxT<=0){ stepSfxT=0.34f; sfx("step"); }
    }

    public String mainActionLabel(){
        if(state!=PLAY) return "ДЕЙСТВИЕ";
        if(hidden) return "ВЫЛЕЗТИ";
        if(smoking){
            if(px>=780) return "ВАГОН "+smokeRightWagon+" >";
            if(px<=220) return "< ВАГОН "+smokeLeftWagon;
            return smokeRested?"ПЕРЕДОХНУТЬ":"ОТДОХНУТЬ";
        }
        if(comp>=0){
            for(Loot l:cur().loot) if(!l.taken&&l.comp==comp&&Math.abs(l.x-px)<90) return "ВЗЯТЬ: "+lootName(l.kind).toUpperCase();
            if(px>EXIT_X-130) return "ВЫЙТИ >";
            if(px<330) return "СПРЯТАТЬСЯ";
            if(!compActionLabel().isEmpty()&&Math.abs(px-540)<135) return compActionLabel();
            return "ЗАПИСКА";
        }
        if(px>=892) return wagon==1?"ЛОКОМОТИВ >":(cur().locked&&!cur().unlocked?"ОТКРЫТЬ":"ВАГОН "+(wagon-1)+" >");
        if(px<=88) return wagon<WAGONS?"< ВАГОН "+(wagon+1):"ТУПИК";
        for(int i=0;i<4;i++) if(Math.abs(DOOR_X[i]-px)<54) return "ВОЙТИ · К"+(i+1);
        if(cur().shortcut&&Math.abs(px-SHORTCUT_X)<44&&wagon>1) return "ПЕРЕХОД";
        return "ДЕЙСТВИЕ";
    }

    public boolean mainActionAvailable(){
        if(state!=PLAY) return false;
        if(hidden) return true;
        if(smoking) return true;
        if(comp>=0){
            for(Loot l:cur().loot) if(!l.taken&&l.comp==comp&&Math.abs(l.x-px)<90) return true;
            if(px>EXIT_X-130) return true;
            if(px<330) return true;
            if(!compActionLabel().isEmpty()&&Math.abs(px-540)<135) return true;
            return true; // осмотреть записку в купе
        }
        if(px>=892) return true; // либо переход, либо объясняет про ключ
        if(px<=88) return wagon<WAGONS;
        for(int i=0;i<4;i++) if(Math.abs(DOOR_X[i]-px)<54) return true;
        if(cur().shortcut&&Math.abs(px-SHORTCUT_X)<44&&wagon>1) return true;
        return false;
    }

    public String actionHint(){
        if(state!=PLAY)return "";
        if(smoking){
            if(px>=780) return "В вагон "+smokeRightWagon+" >";
            if(px<=220) return "< В вагон "+smokeLeftWagon;
            return smokeRested?"Передохнуть":"ОТДОХНУТЬ";
        }
        if(hidden)return "ВЫЛЕЗТИ";
        if(comp>=0){
            for(Loot l:cur().loot) if(!l.taken&&l.comp==comp&&Math.abs(l.x-px)<90) return "ВЗЯТЬ: "+lootName(l.kind);
            if(px>EXIT_X-130) return "ВЫЙТИ в коридор >";
            if(!compActionLabel().isEmpty()&&Math.abs(px-540)<135) return compActionLabel();
            return "Осмотреться";
        }
        if(px>=892) return wagon==1?"В ЛОКОМОТИВ >":(cur().locked&&!cur().unlocked?"Закрыто · нужен ключ":"В вагон "+(wagon-1)+" >");
        if(px<=88) return wagon<WAGONS?"< В вагон "+(wagon+1):"Тупик";
        for(int i=0;i<4;i++) if(Math.abs(DOOR_X[i]-px)<54)
            return "ВОЙТИ · КУПЕ "+(i+1)+(cur().chalk[i]?" +":"");
        if(cur().shortcut&&Math.abs(px-SHORTCUT_X)<44&&wagon>1) return "СЛУЖЕБНЫЙ ПЕРЕХОД";
        return "Осмотреться";
    }

    public String lootName(String k){
        switch(k){case "battery":return "батарейки";case "food":return "еда";case "med":return "лекарство";
            case "key":return "ключ";case "weapon":return "оружие";case "gun":return "пистолет";
            case "ammo":return "патроны";case "memory":return "фрагмент";
            case "backpack":return "рюкзак";default:return k;}
    }

    private void startDoorScene(int kind, int target){
        if(instantTransitions){ completeDoorScene(kind, target); return; }
        doorAnimKind=kind; doorAnimTarget=target; doorAnimT=doorAnimDur;
        doorOpenIdx=(kind==0?target:(kind==1?lastComp:-1));
        doorOpenT=0.55f;
        destX=-1; pendingAttack=false; vx=0;
        setAnim("door",doorAnimDur); sfx("door");
    }

    private void completeDoorScene(int kind, int target){
        if(kind==0){
            comp=target; lastComp=target; px=800; displayPx=800; facing=-1; vx=0;
            transitionT=0.38f; transitionLabel="КУПЕ "+(target+1)+" · ВАГОН "+wagon;
            banner("Купе "+(target+1)+". Дверь выхода — справа.");
            if(meta.verbs[3]) cur().chalk[target]=true;
            for(Enemy e:cur().enemies) if(!e.dead&&e.loc==target){ e.animState=E_APPEAR; e.stateT=0.65f; }
            if(!cur().compEventDone[target]){
                cur().compEventDone[target]=true;
                if(rnd.nextFloat()<0.36f) triggerEvent();
            }
            saveDirty=true;
        } else if(kind==1){
            comp=-1; px=DOOR_X[lastComp]; displayPx=px; facing=1; vx=0;
            doorLocked=false; barricaded=false; mLeaving=false;
            transitionT=0.38f; transitionLabel="КОРИДОР · ВАГОН "+wagon;
            doorOpenIdx=lastComp; doorOpenT=0.45f;
            banner("Коридор вагона "+wagon+".");
            saveDirty=true;
        } else if(kind==2){
            wagonsPassed++; enterSmoking(wagon-1);
        } else if(kind==3){
            enterSmoking(wagon+1);
        } else if(kind==4){
            int n=smokeRightWagon>0?smokeRightWagon:smokeNext;
            enterWagon(n); px=110; displayPx=110; facing=1; vx=0;
            banner("Вагон "+n+" — "+Content.WAGON_TYPES[cur().type]+".");
        } else if(kind==5){
            int n=smokeLeftWagon>0?smokeLeftWagon:wagon;
            enterWagon(n); px=880; displayPx=880; facing=-1; vx=0;
            banner("Обратно в вагон "+n+".");
        }
    }

    public void action(){
        if(state!=PLAY||doorAnimT>0)return;
        if(smoking){
            if(px>=780){ startDoorScene(4,0); return; }
            if(px<=220){ startDoorScene(5,0); return; }
            setAnim("smoke",0.9f); sfx("smoke");
            stamina=100;
            if(!smokeRested){
                smokeRested=true; sanity=clamp(sanity+6);
                if(hp<55f){ hp=clamp(hp+4); floatText(px,300,"Передохнул (+4 ЗД, +6 РАСС)",0xFF9FD8C9); }
                else floatText(px,300,"Передохнул (+6 РАСС)",0xFF9FD8C9);
            } else floatText(px,300,"Силы восстановлены",0xFF9FD8C9);
            msg("Сидишь, куришь, слушаешь колёса. Здесь тебя не тронут. Забег сохранён.");
            saveDirty=true;
            return;
        }
        if(hidden){ hidden=false; setAnim("unhide",0.5f); sfx("hide"); msg("Ты вылезаешь из-под полки."); return; }
        if(comp>=0){
            for(Loot l:cur().loot) if(!l.taken&&l.comp==comp&&Math.abs(l.x-px)<90){ takeLoot(l); return; }
            if(px>EXIT_X-130){ startDoorScene(1,0); return; }
            if(px<330){ hide(); return; }
            if(!compActionLabel().isEmpty()&&Math.abs(px-540)<135){ doCompAction(); return; }
            readNote(); return;
        }
        if(px>=892){
            if(wagon==1){ locomotive(); return; }
            Wagon w=cur();
            ensureLockedKey(w);
            if(w.locked&&!w.unlocked){
                if(keys>0){ keys--; w.unlocked=true; sfx("lock"); floatText(px,280,"ОТКРЫТО!",0xFFE8B34B); msg("Ключ поворачивается. Дальше — хуже."); }
                else {
                    lockedRattleT=0.45f; lockedRattleIdx=4;
                    setAnim("no",0.45f); sfx("door_locked"); vibrateMs=35;
                    floatText(px,280,"ЗАКРЫТО · НУЖЕН КЛЮЧ",0xFFFF6E64);
                    msg("Ручка не поддаётся. Ключ в одном из купе этого вагона.");
                    return;
                }
            }
            startDoorScene(2,0); return;
        }
        if(px<=88){
            if(wagon<WAGONS) startDoorScene(3,0);
            else { setAnim("no",0.4f); sfx("no"); msg("Тупик — дальше вагонов нет. Вперёд только направо."); }
            return;
        }
        for(int i=0;i<4;i++) if(Math.abs(DOOR_X[i]-px)<54){
            startDoorScene(0,i); return;
        }
        if(cur().shortcut&&Math.abs(px-SHORTCUT_X)<44&&wagon>1){
            msg("Служебный переход. Поезд помнит тебя."); sfx("door");
            wagonsPassed++; enterWagon(wagon-1); px=110; displayPx=110; facing=1; return;
        }
        setAnim("no",0.35f); sfx("no");
        msg("Подойди к двери купе, тамбуру или предмету — кнопка справа активируется.");
    }

    public void enterComp(int idx){
        if(state!=PLAY||hidden||smoking||comp>=0||idx<0||idx>3)return;
        if(Math.abs(DOOR_X[idx]-px)<54) action();
        else goTo(DOOR_X[idx],true);
    }

    void takeLoot(Loot l){
        l.taken=true; vibrateMs=30; setAnim("pickup",0.55f); sfx("pickup");
        floatText(l.x,415,"+ "+lootName(l.kind),0xFF9FD8C9);
        burst(l.x,515,0xFFE8B34B,10);
        // Иконка предмета летит к своему слоту в HUD.
        float tx=520f, ty=40f;
        float sx0=l.x/1000f*1280f;
        switch(l.kind){
            case "food": tx=72f; ty=670f; break;
            case "med": tx=192f; ty=670f; break;
            case "battery": tx=312f; ty=670f; break;
            case "memory": tx=432f; ty=670f; break;
            case "gun": case "ammo": tx=1195f; ty=582f; break;
            default: tx=580f; ty=42f; break;
        }
        flyingIcons.add(new FlyingIcon(sx0,500f,tx,ty,l.kind));
        switch(l.kind){
            case "battery":
                if(battery<40){ battery=clamp(battery+45); msg("Вставил свежие батарейки (+45%)."); }
                else { batteries++; msg("Батарейки в запас (+1). Жми БАТАР. при разрядке."); }
                break;
            case "food": food++; msg("Еда. Ещё на один вагон хватит."); break;
            case "med": med++; msg("Лекарство. Руки дрожат меньше."); break;
            case "key": keys++; msg("Ключ от перехода. Тяжёлый, как вина."); break;
            case "weapon": {
                String[] ws={"Труба","Топор","Нож","Гаечный ключ"};
                weapon=ws[rnd.nextInt(ws.length)]; weaponDmg=16+rnd.nextInt(14); weaponDur=5+rnd.nextInt(6);
                msg(weapon+". Хватит ненадолго."); break;
            }
            case "gun": gun=true; ammo+=2+rnd.nextInt(3); msg("Пистолет. Патронов мало. Очень мало."); break;
            case "ammo": ammo+=1+rnd.nextInt(3); msg("Патроны. Считай каждый."); break;
            case "memory": gainMemory(); break;
            case "backpack":
                food+=meta.lostFood; med+=meta.lostMed; batteries++;
                battery=clamp(battery+meta.lostBat);
                msg("Твой рюкзак. Внутри записка: «Я погиб у вагона "+meta.lastDeathWagon+". Не повторяй».");
                meta.lostFood=meta.lostMed=meta.lostBat=0; break;
        }
        noise+=(cur()!=null&&cur().anomaly==0)?0.18f:0.3f;
    }

    public void swapBattery(){
        if(state!=PLAY) return;
        if(batteries<=0){
            setAnim("no",0.4f); sfx("no"); vibrateMs=20;
            floatText(px,280,"НЕТ БАТАРЕЕК",0xFFFF6E64);
            msg("Запасных батареек нет. Ищи их в купе.");
            return;
        }
        if(battery>=95f){
            setAnim("no",0.35f); sfx("no");
            msg("Фонарь почти полный ("+(int)battery+"%). Побереги батарейку.");
            return;
        }
        batteries--;
        battery=clamp(battery+65f);
        flashlight=true;
        setAnim("battery",0.65f); sfx("battery"); vibrateMs=28;
        floatText(px,280,"+65% БАТАРЕЯ",0xFFE8B34B);
        msg("Щелчок — новая батарейка в фонаре. Свет снова тёплый.");
    }

    public void tapEnemy(Enemy e){
        if(state!=PLAY||hidden||e==null||e.dead)return;
        if((e.x>=px?1:-1)!=facing){ lastFacing=facing; facing=e.x>=px?1:-1; turnT=0.22f; }
        if(Math.abs(e.x-px)<=150){ destX=-1; pendingAttack=false; attack(); }
        else {
            pendingAttack=true; destAction=false;
            destX=Math.max(MIN_PX,Math.min(MAX_PX,e.x-(e.x>px?95:-95)));
            msg("Идёшь к врагу…");
        }
    }

    public void attack(){
        if(state!=PLAY||hidden||doorAnimT>0)return;
        if(stamina<9){ setAnim("no",0.4f); sfx("no"); floatText(px,280,"НЕТ СИЛ",0xFFFF6E64); msg("Выдыхаешься. Пережди секунду."); return; }
        stamina-=9;
        noise+=(cur()!=null&&cur().anomaly==0)?0.6f:1f;
        attackT=0.42f;
        Enemy best=null; float bd=155;
        for(Enemy e:cur().enemies) if(!e.dead&&e.loc==comp&&Math.abs(e.x-px)<bd){bd=Math.abs(e.x-px);best=e;}
        if(best==null){
            sfx("miss");
            floatText(px,300,"ПРОМАХ",0xFFCFC7B8);
            msg(weapon.isEmpty()?"Ты машешь кулаком в пустоту.":"Взмах мимо.");
            return;
        }
        facing=best.x>=px?1:-1;
        float dmg=weapon.isEmpty()?10:weaponDmg;
        if(meta.chosenKeepsake==0) dmg+=3;
        best.hp-=dmg; best.flashT=0.30f; best.staggerT=0.42f; best.windup=0;
        best.animState=E_STAGGER; best.stateT=0.42f;
        best.vx+=facing*290f;
        vibrateMs=55; hitStopT=0.07f; shakeT=0.22f; sfx("hit");
        burst(best.x,490,0xFFB03030,16); burst(best.x,545,0xFFCFC7B8,8);
        floatText(best.x,225,"-"+(int)dmg,0xFFFFD94D);
        boolean broke=false; String brokeName=weapon;
        if(!weapon.isEmpty()&&--weaponDur<=0){
            broke=true; weapon=""; weaponDmg=8;
            floatText(px,240,"СЛОМАНО!",0xFFFF8A6E);
        }
        if(best.hp<=0){
            best.dead=true; best.deathT=0.85f; best.animState=E_DEATH; best.stateT=0.85f;
            sanity=clamp(sanity-5);
            floatText(best.x,190,"УБИТ",0xFFFF6E64);
            msg(sc().enemyName+" оседает."+(broke?" "+brokeName+" ломается.":" Тишина хуже."));
        } else if(broke){
            msg(brokeName+" ломается в руках. Дальше — кулаками.");
        } else {
            msg("Попадание! Оно отлетает назад.");
        }
    }

    public void shoot(){
        if(state!=PLAY||hidden||doorAnimT>0)return;
        if(!gun){ setAnim("no",0.4f); sfx("no"); msg("Пистолета нет. Он редко попадается в купе."); return; }
        if(ammo<=0){ setAnim("no",0.4f); sfx("no"); floatText(px,280,"НЕТ ПАТРОНОВ",0xFFFF6E64); msg("Щелчок. Барабан пуст."); return; }
        ammo--; noise+=(cur()!=null&&cur().anomaly==0)?1.8f:3f;
        muzzleT=0.16f; muzzleX=px+facing*55; muzzleHitX=Math.min(MAX_PX,Math.max(MIN_PX,px+facing*650));
        screenFlashT=0.08f; screenFlashColor=0x55FFE08A; shakeT=0.28f; vibrateMs=90; sfx("gun");
        Enemy best=null; float bd=700;
        for(Enemy e:cur().enemies) if(!e.dead&&e.loc==comp&&(e.x-px)*facing>0&&Math.abs(e.x-px)<bd){bd=Math.abs(e.x-px);best=e;}
        if(best!=null){
            muzzleHitX=best.x;
            best.hp-=65; best.flashT=0.3f; best.staggerT=0.40f; best.animState=E_STAGGER; best.stateT=0.40f; best.vx+=facing*340f;
            hitStopT=0.09f; burst(best.x,490,0xFFB03030,22); burst(best.x,490,0xFFFFD94D,10);
            floatText(best.x,220,"-65",0xFFFFD94D);
            if(best.hp<=0){ best.dead=true; best.deathT=0.85f; best.animState=E_DEATH; best.stateT=0.85f; floatText(best.x,185,"УБИТ",0xFFFF6E64); msg("Выстрел. Оно падает. Поезд вздрагивает."); }
        } else {
            floatText(px+facing*160,300,"ПРОМАХ",0xFFCFC7B8);
            msg("Выстрел в темноту. Он услышал.");
        }
    }

    public void goTo(float x,boolean act){
        if(state==PLAY&&!hidden&&doorAnimT<=0){
            pendingAttack=false; destX=Math.max(MIN_PX,Math.min(MAX_PX,x)); destAction=act;
        }
    }
    public void dodge(int dir){
        if(state!=PLAY||hidden||doorAnimT>0)return;
        if(dodgeCd>0f){ setAnim("no",0.25f); sfx("no"); msg("Ещё переводишь дыхание после уклонения."); return; }
        if(stamina<16){ setAnim("no",0.4f); sfx("no"); floatText(px,280,"НЕТ СИЛ",0xFFFF6E64); msg("Не хватает выносливости для уклонения."); return; }
        dir=dir<0?-1:1;
        dodgeDir=dir; dodgeGhostX=px;
        stamina-=16; dodgeT=0.48f; dodgeCd=0.65f; destX=-1; pendingAttack=false; setAnim("dodge",0.48f); sfx("dodge");
        px=Math.max(MIN_PX,Math.min(MAX_PX,px+dir*115)); facing=dir; noise+=0.35f;
        burst(dodgeGhostX,625,0x99CFC7B8,7);
        msg("Уклонение!");
    }
    public void block(){
        if(state!=PLAY||hidden||doorAnimT>0)return;
        if(stamina<8){ setAnim("no",0.35f); sfx("no"); floatText(px,280,"НЕТ СИЛ",0xFFFF6E64); msg("Не хватает выносливости для блока."); return; }
        stamina-=8;
        blockT=0.72f; setAnim("block",0.72f); sfx("block");
        msg("Блок. Держись.");
    }
    public void holdBreath(){
        if(state==PLAY&&hidden){
            breathT=2.4f;
            floatText(px,470,"Не дышишь",0xFF9FD8C9);
            msg("Не дышишь. Фонарь качается рядом.");
        }
    }
    public boolean enemyHere(){
        if(cur()==null)return false;
        for(Enemy e:cur().enemies) if(!e.dead&&e.loc==comp)return true;
        return false;
    }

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
            case 0:
                setAnim("pickup",0.6f); sfx("pickup");
                if(rnd.nextBoolean()){ food++; floatText(px,300,"+ еда",0xFF9FD8C9); msg("Обыскал купе: нашёл еду под подушкой."); }
                else { batteries++; floatText(px,300,"+ батарейка",0xFF9FD8C9); msg("Обыскал купе: запасная батарейка в чемодане."); }
                noise+=0.5f; break;
            case 1:
                sanity=clamp(sanity+8);
                openNote("Разговор в купе", "Пассажир шепчет:\n\n«"+Content.COMP_PASSENGER[w.passenger[comp]]+"».\n\nОн смотрит на твой шрам и молчит.");
                break;
            case 2:
                setAnim("note",0.6f); msg("Загадка купе: что-то здесь не сходится…");
                triggerEvent(); break;
            case 3:
                if(food>0){
                    setAnim("eat",0.7f); sfx("pickup"); food--; ticketsEarned+=3; sanity=clamp(sanity+10);
                    floatText(px,300,"+3 обрывка билета",0xFFE8B34B);
                    msg("Ты отдал еду пассажиру — он отдал обрывок твоего билета.");
                } else {
                    setAnim("no",0.5f); sfx("no"); sanity=clamp(sanity-6); floatText(px,300,"-6 рассудок",0xFFFF6E64);
                    msg("Пассажир просит еды, а у тебя пусто. Стыдно и холодно.");
                }
                break;
            case 4:
                if(rnd.nextFloat()<0.45f){
                    hp-=9; hurtT=0.5f; setAnim("hurt",0.5f); sfx("hurt"); vibrateMs=70; shakeT=0.2f;
                    screenFlashT=0.14f; screenFlashColor=0x44CC2222;
                    floatText(px,280,"-9 ЛОВУШКА",0xFFFF6E64);
                    msg("Ловушка: чемодан падает, стекло режет руку. Шум на весь вагон."); noise+=2f;
                } else {
                    setAnim("pickup",0.6f); sfx("pickup"); med++; floatText(px,300,"+ лекарство",0xFF9FD8C9);
                    msg("Проверил осторожно: лекарство, а не ловушка.");
                }
                if(hp<=0) die("Ловушка в купе "+(comp+1)+", вагон "+wagon+".");
                break;
            default:
                if(flashlight){
                    sanity=clamp(sanity-10); setAnim("hurt",0.5f); sfx("hurt"); anomalyPulseT=1.4f;
                    floatText(px,280,"-10 рассудок",0xFFFF6E64);
                    msg("Аномалия вспыхивает от света фонаря. Выключи его здесь.");
                } else {
                    gainMemory(); sfx("pickup"); floatText(px,280,"+ воспоминание",0xFFE8B34B);
                    msg("В темноте аномалия шепчет правду. Ты запоминаешь.");
                }
                break;
        }
        vibrateMs=Math.max(vibrateMs,35);
    }

    public void readNote(){
        if(state!=PLAY||comp<0)return;
        List<String> pool=new ArrayList<>();
        for(String n:sc().notes) if(!usedNotes.contains(n)) pool.add(n);
        if(pool.isEmpty()){ usedNotes.clear(); Collections.addAll(pool, sc().notes); }
        String text=pool.get(rnd.nextInt(pool.size()));
        usedNotes.add(text);
        sanity=clamp(sanity-2);
        openNote("Записка · Купе "+(comp+1), text);
    }

    public void toggleFlashlight(){
        if(state!=PLAY)return;
        if(!flashlight&&battery<=0){
            if(batteries>0){ swapBattery(); return; }
            setAnim("no",0.45f); sfx("no");
            floatText(px,300,"БАТАРЕЙКИ СЕЛИ",0xFFFF6E64);
            msg("Фонарь не включается: батарейки сели и запас пуст. Ищи их в купе.");
            return;
        }
        flashlight=!flashlight; sfx("flash");
        msg(flashlight?"Фонарь включён. Тебя видно лучше.":"Темно. Рассудок тает быстрее, но ты тише.");
    }

    public void hide(){
        if(state!=PLAY)return;
        if(comp<0){ setAnim("no",0.4f); sfx("no"); msg("Прятаться можно в купе, под нижней полкой слева."); return; }
        hidden=!hidden; destX=-1; pendingAttack=false; vx=0;
        setAnim(hidden?"hide":"unhide",0.55f); sfx("hide");
        msg(hidden?"Ты под полкой. Выключи фонарь и затаи дыхание.":"Ты вылезаешь из-под полки.");
    }

    public void useFood(){
        if(state!=PLAY)return;
        if(food<=0){ setAnim("no",0.45f); sfx("no"); floatText(px,300,"НЕТ ЕДЫ",0xFFFF6E64); msg("Еды нет. Ищи в купе: обыскать или находки."); vibrateMs=25; return; }
        food--; setAnim("eat",0.7f); sfx("eat");
        floatText(px,300,"+22 здоровье",0xFF7BC47F);
        hp=clamp(hp+22); sanity=clamp(sanity+6);
        msg("Ты ешь. Вкус как дома. Почти.");
    }

    public void useMed(){
        if(state!=PLAY)return;
        if(med<=0){ setAnim("no",0.45f); sfx("no"); floatText(px,300,"НЕТ ЛЕКАРСТВА",0xFFFF6E64); msg("Лекарства нет. Ищи в купе и у пассажиров."); vibrateMs=25; return; }
        med--; setAnim("med",0.7f); sfx("med");
        floatText(px,300,"+38 здоровье",0xFF7BC47F);
        hp=clamp(hp+38); sanity=clamp(sanity+4);
        msg("Лекарство. Боль отступает на вагон.");
    }

    public void listen(){
        if(state!=PLAY)return;
        if(!meta.verbs[0]){ setAnim("no",0.35f); sfx("no"); msg("Навык «Слушать» откроется в Журнале за обрывки билета."); return; }
        listenT=3f; sfx("note");
        int near=0; for(Enemy e:cur().enemies) if(!e.dead&&e.loc!=comp)near++;
        msg(near>0?"За стеной: "+near+" x "+sc().enemyName.toLowerCase()+".":"За стеной тихо. Слишком тихо.");
    }
    public void lockDoor(){
        if(state!=PLAY)return;
        if(comp<0){ msg("Запереть можно только дверь купе."); return; }
        if(!meta.verbs[1]){ setAnim("no",0.35f); sfx("no"); msg("Навык «Запирать» откроется в Журнале."); return; }
        doorLocked=!doorLocked; sfx("lock");
        msg(doorLocked?"Дверь купе заперта. Задержит его.":"Дверь открыта.");
    }
    public void barricade(){
        if(state!=PLAY)return;
        if(comp<0){ msg("Баррикаду можно поставить только у двери купе."); return; }
        if(!meta.verbs[4]){ setAnim("no",0.35f); sfx("no"); msg("Навык «Баррикада» откроется в Журнале."); return; }
        if(barricaded){ msg("Баррикада уже стоит у двери."); return; }
        if(food>0||weaponDur>0){
            if(weaponDur>0){ if(--weaponDur<=0){ weapon=""; weaponDmg=8; } }
            else food--;
            barricaded=true; sfx("lock");
            floatText(px,280,"БАРРИКАДА",0xFFE8B34B);
            msg("Баррикада у двери. Монстру придётся постараться.");
        } else {
            setAnim("no",0.4f); sfx("no");
            msg("Нечем баррикадировать дверь (нужна еда или оружие).");
        }
    }

    public boolean trueEndingUnlocked(){
        int wins=0,truth=0;
        for(int i=0;i<5;i++){ if(meta.scenarioWin[i])wins++; truth+=meta.truth[i]; }
        return wins>=5||truth>=15;
    }
    public void wagonZero(){
        trueEnding=true; endingChoice=true; setState(EVENT); eventT=0.32f; sfx("horn");
        currentEvent=new Content.Event("Вагон 0",
            "Пять историй — одна жизнь. Твоя. Ветеран, муж, отец, машинист, труп.\nПоезд №7 разрезал твою память, а он — Смерть, Перевозчик, Компостер —\nсобирал твой билет из пяти обрывков. Теперь билет целый. И не пробит.",
            "Пробить свой билет и сойти","Занять место Контролёра","","");
    }
    public void chooseEvent(int idx){
        if(state!=EVENT)return;
        sfx("ui");
        if(trueEnding){ finishTrueEnding(idx); return; }
        if(endingChoice){ finishEnding(idx); return; }
        String eff=idx==0?currentEvent.ea:currentEvent.eb;
        if(eff!=null&&eff.contains("key-1")){
            if(keys<=0){
                noise+=1f; currentEvent=null; setState(PLAY); sfx("no");
                floatText(px,280,"НУЖЕН КЛЮЧ",0xFFFF6E64);
                msg("Ключа нет — замок не поддаётся. Приходится уйти ни с чем.");
                return;
            }
            Wagon w=cur();
            boolean curLocked=w!=null&&w.locked&&!w.unlocked;
            boolean hasOtherKey=false;
            if(w!=null) for(Loot l:w.loot) if(!l.taken&&"key".equals(l.kind)){ hasOtherKey=true; break; }
            if(curLocked&&keys<=1&&!hasOtherKey){
                noise+=2f; hp=clamp(hp-4f); med+=1; battery=clamp(battery+15f);
                currentEvent=null; setState(PLAY); sfx("hurt");
                floatText(px,280,"ВЗЛОМАЛ!",0xFFE8B34B);
                msg("Ключ нужен для тамбура — пришлось выбить дверь плечом (-4 ЗД, много шума).");
                if(hp<=0) die("Травма при взломе двери в вагоне "+wagon+".");
                return;
            }
        }
        if(meta.chosenKeepsake==1&&currentEvent!=null&&
           (currentEvent.title.contains("Письм")||currentEvent.title.contains("Фото")||(eff!=null&&eff.contains("memory")))){
            sanity=clamp(sanity+4);
        }
        applyEffect(eff);
        currentEvent=null; setState(PLAY);
        if(hp<=0) die("Событие в вагоне "+wagon+" оказалось последним.");
    }

    public void locomotive(){
        trueEnding=false; endingChoice=true; setState(EVENT); eventT=0.32f; sfx("door");
        boolean deep=meta.truth[scenario]>=4||memories>=4;
        currentEvent=new Content.Event("Локомотив",
            "Кабина пуста. Тормоз, дверь и правда о тебе — всё здесь.\nФрагментов воспоминаний: "+memories+"/5. Журнал помнит: "+meta.truth[scenario]+"/5.",
            "Принять правду и остановить поезд",
            deep?"Назвать правду вслух (фрагменты собраны)":"Сбежать в снег",
            "","");
    }
    public void finishEnding(int idx){
        won=true; setState(END); sfx("win");
        boolean deep=meta.truth[scenario]>=4||memories>=4;
        if(idx==0){ endTitle="ПОЕЗД ОСТАНОВЛЕН"; endText=sc().endingAccept; }
        else if(idx==1&&deep){ endTitle="ПРАВДА НАЗВАНА"; endText=sc().endingAccept+"\n\nТы называешь всё вслух, по именам. Поезд останавливается мягко,\nкак будто его наконец отпустили. Журнал проводника закрыт."; }
        else if(idx==1){ endTitle="СНЕГ"; endText=sc().endingEscape; }
        else { endTitle="НОВЫЙ ПРОВОДНИК"; endText=sc().endingStay; }
        settleRun(true);
    }
    public void finishTrueEnding(int idx){
        trueEnding=false; endingChoice=false; won=true; setState(END); sfx("win");
        if(idx==0){ endTitle="БИЛЕТ ПРОБИТ"; endText="Компостер щёлкает. Дыра в билете — как рассвет.\nТы сходишь на станции, которой не было на карте.\nПять пассажиров машут тебе из окон. Поезд уходит. Наконец — без тебя."; }
        else if(idx==1){ endTitle="НОВЫЙ КОНТРОЛЁР"; endText="Ты берёшь фонарь перевозчика и связку ключей. Лицо становится тьмой.\nТеперь пассажиры будут звать тебя по-разному и никогда — по имени.\nШаги медленные. Река широкая. Поезд доволен."; }
        else { endTitle="РАСПИСАНИЕ РАЗОРВАНО"; endText="Ты рвёшь расписание на пять частей — по одной на историю.\nПоезд останавливается между станциями, между винами, между жизнями.\nВсе выходят. Даже Контролёр. Особенно Контролёр."; }
        ticketsEarned=25; meta.tickets+=25; meta.wins++; hasActiveRun=false; saveDirty=true;
    }
    public String where(){ return (comp>=0?"купе "+(comp+1):"коридор")+", вагон "+wagon; }
    public void die(String cause){
        if(state==END)return;
        setState(END); won=false; setAnim("death",1.2f); sfx("death"); endTitle="ПОЕЗД ИДЁТ ДАЛЬШЕ";
        endText="Причина смерти: "+cause+"\nМесто: "+where()+" из "+WAGONS+".\nНо поезд запомнил тебя: рюкзак, журнал и фрагменты правды остались.";
        meta.lastDeathWagon=wagon; meta.lastDeathScenario=scenario;
        meta.lostFood=Math.min(food,2); meta.lostMed=Math.min(med,1); meta.lostBat=(int)(battery/3);
        settleRun(false);
    }
    void settleRun(boolean win){
        hasActiveRun=false; saveDirty=true;
        meta.runs++; if(win)meta.wins++; else meta.deaths++;
        meta.keepsake[scenario]=true;
        if(win)meta.scenarioWin[scenario]=true;
        ticketsEarned+=wagonsPassed+memories*2+(win?20:0);
        meta.tickets+=ticketsEarned;
    }

    // ---------- Тик мира ----------
    public void tick(float dt){
        time+=dt;
        if(msgT>0)msgT-=dt; if(bannerT>0)bannerT-=dt; if(transitionT>0)transitionT-=dt;
        if(graceT>0)graceT-=dt; if(eventT>0)eventT-=dt; if(animT>0)animT-=dt;
        if(shakeT>0)shakeT-=dt; if(turnT>0)turnT-=dt; if(doorOpenT>0)doorOpenT-=dt;
        if(screenFlashT>0)screenFlashT-=dt; if(screenAnimT>0)screenAnimT-=dt;
        if(hintAnimT>0)hintAnimT-=dt; if(lockedRattleT>0)lockedRattleT-=dt;
        if(anomalyPulseT>0)anomalyPulseT-=dt; if(anomalyDoorT>0)anomalyDoorT-=dt;

        // Плавная анимация подшаг -> удар -> возврат.
        if(attackT>0){
            float p=1f-attackT/0.42f;
            if(p<0.32f) attackOffsetX=facing*(46f*(p/0.32f));
            else if(p<0.62f) attackOffsetX=facing*46f;
            else attackOffsetX=facing*(46f*(1f-(p-0.62f)/0.38f));
        } else attackOffsetX=0f;

        // Сглаживание шкал HUD (никаких скачков).
        dispHp+=(hp-dispHp)*Math.min(1f,dt*9f);
        if(ghostHp>hp) ghostHp=Math.max(hp,ghostHp-dt*22f); else ghostHp=hp;
        dispSanity+=(sanity-dispSanity)*Math.min(1f,dt*9f);
        dispBattery+=(battery-dispBattery)*Math.min(1f,dt*9f);
        dispStamina+=(stamina-dispStamina)*Math.min(1f,dt*12f);

        // Анимация свитка записки.
        if(state==NOTE){
            if(noteClosing){
                noteAnim-=dt/0.26f;
                if(noteAnim<=0f){ noteAnim=0f; noteClosing=false; setState(prevState==NOTE?PLAY:prevState); }
            } else {
                noteAnim=Math.min(1f,noteAnim+dt/0.28f);
            }
        }

        // Перелёт иконок подобранных предметов в HUD.
        for(int i=flyingIcons.size()-1;i>=0;i--){
            FlyingIcon fi=flyingIcons.get(i);
            fi.t+=dt;
            if(fi.t>=fi.dur) flyingIcons.remove(i);
        }

        displayPx+=(px-displayPx)*Math.min(1f,dt*20f); if(Math.abs(px-displayPx)<0.6f)displayPx=px;
        for(int i=floats.size()-1;i>=0;i--){ FloatText f=floats.get(i); f.t-=dt; f.y-=dt*52; if(f.t<=0)floats.remove(i); }
        for(int i=ripples.size()-1;i>=0;i--){ Ripple rp=ripples.get(i); rp.t-=dt; if(rp.t<=0)ripples.remove(i); }

        if(cur()!=null) for(Enemy e:cur().enemies){
            if(e.flashT>0)e.flashT-=dt;
            if(e.staggerT>0)e.staggerT-=dt;
            if(e.lungeT>0)e.lungeT-=dt;
            if(e.dead&&e.deathT>0)e.deathT=Math.max(0,e.deathT-dt);
            if(Math.abs(e.vx)>1f){
                float prevEx=e.x;
                e.x=Math.max(75,Math.min(925,e.x+e.vx*dt));
                e.vx*=(float)Math.pow(0.06,dt);
                if(!e.dead) e.walkPhase+=Math.abs(e.x-prevEx)/64f;
            } else e.vx=0;
        }
        if(moveT>0){
            moveT-=dt;
            if(moveT<=0){ moving=false; vx=0; }
        } else {
            vx*=(float)Math.pow(0.04,dt);
            visualTilt*=(float)Math.pow(0.04,dt);
        }
        if(muzzleT>0)muzzleT-=dt; if(hurtT>0)hurtT-=dt; if(listenT>0)listenT-=dt;
        if(attackT>0)attackT-=dt; if(blockT>0)blockT-=dt; if(dodgeT>0)dodgeT-=dt; if(dodgeCd>0)dodgeCd-=dt; if(breathT>0)breathT-=dt;
        for(int i=particles.size()-1;i>=0;i--){
            Particle pt=particles.get(i); pt.t-=dt; pt.x+=pt.vx*dt; pt.y+=pt.vy*dt; pt.vy+=520*dt;
            if(pt.t<=0)particles.remove(i);
        }
        if(hitStopT>0){ hitStopT-=dt; return; }
        if(state!=PLAY)return;

        // Завершение анимации открытия двери -> переход.
        if(doorAnimT>0){
            doorAnimT-=dt;
            if(doorAnimT<=0f){
                int k=doorAnimKind, tgt=doorAnimTarget;
                doorAnimKind=-1;
                completeDoorScene(k,tgt);
            }
            return;
        }

        if(smoking){ sanity=clamp(sanity+dt*2.2f); stamina=Math.min(100,stamina+dt*24f); }
        if(destX>=0&&!hidden){
            float dist=destX-px;
            if(Math.abs(dist)<14){
                destX=-1;
                if(pendingAttack){
                    pendingAttack=false; Enemy near=null; float bd=190;
                    for(Enemy e:cur().enemies) if(!e.dead&&e.loc==comp&&Math.abs(e.x-px)<bd){bd=Math.abs(e.x-px);near=e;}
                    if(near!=null){ facing=near.x>=px?1:-1; attack(); }
                    else floatText(px,300,"Враг ушёл",0xFFCFC7B8);
                } else if(destAction){ destAction=false; action(); }
            } else move(dist>0?1:-1,dt);
        }

        float d=difficulty(wagon);
        Wagon w=cur();
        if(w==null) return;

        // Медленный честный разряд фонаря: 100% на ~6.0 минут (0.28/с) без улучшений,
        // до ~10.4 минут (0.16/с) на уровне 3.
        if(flashlight&&battery>0){
            float batRate=(0.28f-meta.upgrades[0]*0.04f)*(w.anomaly==3?1.5f:1f);
            battery=Math.max(0,battery-dt*batRate);
        }
        if(battery<=0&&flashlight){
            flashlight=false;
            msg(batteries>0?"Фонарь погас! Нажми «БАТАР.» слева внизу.":"Батарейки сели. В темноте рассудок тает быстрее.");
        }

        float sanDrain=(flashlight?0.08f:0.48f)+d*0.20f-meta.upgrades[3]*0.04f;
        if(!flashlight&&meta.chosenKeepsake==2) sanDrain*=0.75f;
        if(w.anomaly==1) sanDrain*=1.8f;
        if(hidden) sanDrain+=0.25f;
        if(smoking) sanDrain=0f;
        sanity=clamp(sanity-dt*Math.max(0f,sanDrain));
        if(sanity<=0&&!smoking) hp-=dt*1.5f;
        stamina=Math.min(100,stamina+dt*(w.anomaly==1?8f:14f));
        noise=Math.max(0,noise-dt*0.14f);
        if(hp<=0){
            die(sanity<=0?"Рассудок не выдержал ("+where()+"). Темнота и аномалии съели тебя.":"Здоровье кончилось ("+where()+").");
            return;
        }

        // Разводим живых врагов, чтобы они не слипались.
        for(int i=0;i<w.enemies.size();i++){
            Enemy a=w.enemies.get(i); if(a.dead)continue;
            for(int j=i+1;j<w.enemies.size();j++){
                Enemy b=w.enemies.get(j); if(b.dead||b.loc!=a.loc)continue;
                float sep=b.x-a.x;
                if(Math.abs(sep)<58){
                    float push=(58-Math.abs(sep))*0.5f*(sep>=0?1:-1);
                    a.x=Math.max(75,Math.min(925,a.x-push*dt*4));
                    b.x=Math.max(75,Math.min(925,b.x+push*dt*4));
                }
            }
        }

        for(Enemy e:w.enemies){
            if(smoking) break;
            if(updateEnemy(e,dt,w,d)) return;
        }
        tickMonster(dt,d);
    }

    // Полноценная машина анимационных состояний врагов: шаг синхронизирован с walkPhase.
    boolean updateEnemy(Enemy e, float dt, Wagon w, float d){
        if(e.dead||e.loc!=comp) return false;
        e.atkCd=Math.max(0,e.atkCd-dt);
        if(e.staggerT>0){
            e.animState=E_STAGGER; e.stateT=e.staggerT; e.windup=0; return false;
        }
        if(e.animState==E_APPEAR){
            e.stateT-=dt;
            if(e.stateT<=0){ e.animState=E_IDLE; e.stateT=0.45f; }
            return false;
        }
        if(hidden){
            // Под полкой враги теряют героя и бродят, ищут.
            e.windup=Math.max(0,e.windup-dt*2f);
            e.animState=E_SEARCH;
            float patrol=(float)Math.sin(time*0.85f+e.maxHp)*e.speed*0.45f;
            float prevX=e.x;
            e.x=Math.max(360f,Math.min(890f,e.x+patrol*dt));
            float step=e.x-prevX;
            if(Math.abs(step)>0.01f) e.facing=step>0?1:-1;
            e.walkPhase+=Math.abs(step)/52f;
            return false;
        }
        if(e.animState==E_STRIKE||e.animState==E_MISS){
            e.stateT-=dt;
            if(e.stateT<=0){ e.animState=E_IDLE; e.stateT=0.25f; }
            return false;
        }
        float dist=e.x-px;
        float absDist=Math.abs(dist);
        if(e.noticeT<=0&&absDist<420f){
            e.noticeT=1f; e.facing=px>=e.x?1:-1; e.animState=E_ALERT; e.stateT=0.35f; return false;
        }
        if(e.animState==E_ALERT){
            e.facing=px>=e.x?1:-1;
            e.stateT-=dt;
            if(e.stateT<=0) e.animState=E_WALK;
            return false;
        }
        boolean recognized=meta.truth[scenario]>=2||meta.runs>=2;
        float needWind=recognized?0.80f:0.60f;
        if(e.animState==E_WINDUP){
            e.facing=px>=e.x?1:-1;
            e.windup+=dt;
            e.stateT=Math.max(0,needWind-e.windup);
            if(absDist>115f||dodgeT>0.1f){
                e.windup=0; e.atkCd=0.95f; e.animState=E_MISS; e.stateT=0.38f;
                sfx("miss");
                floatText(px,255,"УШЁЛ!",0xFF7BC47F);
                msg("Ты успел уйти от замаха!");
                return false;
            }
            if(e.windup>=needWind){
                e.windup=0; e.atkCd=1.12f; e.lungeT=0.25f; e.animState=E_STRIKE; e.stateT=0.28f;
                e.facing=px>=e.x?1:-1;
                float dmg=blockT>0?e.dmg*0.35f:e.dmg;
                hp-=dmg; sanity=clamp(sanity-(dmg>0?3:0));
                hurtT=0.45f; setAnim("hurt",0.45f); sfx("hurt");
                screenFlashT=0.14f; screenFlashColor=0x44CC1E1E;
                shakeT=0.18f; vibrateMs=60;
                floatText(px,255,"-"+(int)Math.ceil(dmg),0xFFFF6E64);
                msg(blockT>0?"Блок принял удар. Урон меньше.":sc().enemyName+" бьёт.");
                if(hp<=0){
                    die(sc().enemyName+" убил тебя в бою ("+where()+").");
                    return true;
                }
            }
            return false;
        }
        if(absDist<=78f&&e.atkCd<=0){
            e.facing=px>=e.x?1:-1; e.animState=E_WINDUP; e.windup=0f; e.stateT=needWind; sfx("windup"); return false;
        }
        // Преследование: направление и скорость шага строго совпадают с walkPhase.
        float flashSlow=meta.chosenKeepsake==3?0.45f:0.62f;
        float sp=e.speed*(w.anomaly==1?0.62f:1f)*(flashlight&&absDist<260?flashSlow:1f);
        if(absDist>62f){
            e.animState=E_WALK;
            float step=-Math.signum(dist)*Math.min(absDist-60f,sp*dt);
            if(Math.abs(step)>0.01f) e.facing=step>0?1:-1;
            e.x=Math.max(75,Math.min(925,e.x+step));
            e.walkPhase+=Math.abs(step)/52f;
        } else {
            e.facing=px>=e.x?1:-1;
            e.animState=E_IDLE;
        }
        return false;
    }

    // Редкое напряжённое появление Контролёра как событие с честным предупреждением фонаря.
    void tickMonster(float dt,float d){
        if(graceT>0||smoking||wagon==startWagon){
            if(mState!=M_COOLDOWN&&(smoking||wagon==startWagon)){
                mState=M_COOLDOWN; mCooldown=Math.max(mCooldown,45f); mLoc=-1; mLeaving=false;
            }
            return;
        }
        switch(mState){
            case M_COOLDOWN:
                mCooldown-=dt*(1f+noise*0.08f+(directorPressure>0?0.12f:0f));
                mWagon=Math.min(WAGONS,wagon+Math.max(2,(int)(mCooldown/14f)));
                if(mCooldown<=0){
                    mState=M_WARNING;
                    mWarnDur=Math.max(7.5f,10.2f-d*2.4f);
                    mStateT=mWarnDur;
                    lastWarnLeadSec=mWarnDur;
                    mWagon=Math.min(WAGONS,wagon+1); mLoc=-1; mLeaving=false;
                    sfx("monster_warn");
                    msg("Фонарь нервно мигает... Это не батарейка — ОН близко!");
                }
                break;
            case M_WARNING:
                mStateT-=dt;
                if(mStateT<=0){
                    mState=M_ENTER; mAppearances++; mDodgeCount=0;
                    mWagon=wagon; mStateT=0.8f; mLeaving=false;
                    mLoc=(comp>=0?comp:-1);
                    mX=(comp>=0?EXIT_X-20f:(px>500?92f:908f));
                    mFacing=(comp>=0?-1:(mX<500?1:-1));
                    sfx("door");
                    banner("ОН ВОШЁЛ В ВАГОН "+wagon+"! Прячься под полку или уходи.");
                }
                break;
            case M_ENTER: {
                mStateT-=dt;
                float enterDir=(comp>=0?-1f:(mX<500?1f:-1f));
                mFacing=enterDir>=0?1:-1;
                mX+=enterDir*28f*dt;
                mWalkPhase+=28f*dt/58f;
                if(mStateT<=0){ mState=M_STALK; mStateT=0f; }
                break;
            }
            case M_STALK:
                if(mStateT>0f){ mStateT-=dt; break; } // короткая передышка после первого уклонения
                if(comp!=mLoc){
                    float slow=(barricaded?0.4f:1f)*(doorLocked?0.6f:1f);
                    mEnterT+=dt*slow;
                    if(!mWarned){ mWarned=true; msg("Он у двери купе. Фонарь качается. Прячься под полку!"); }
                    if(mEnterT>=2.6f){
                        mEnterT=0f; mWarned=false; mLoc=comp;
                        mX=(comp>=0?EXIT_X-20f:DOOR_X[Math.max(0,Math.min(3,lastComp))]);
                        mFacing=(comp>=0?-1:(px>=mX?1:-1));
                        sfx("door");
                    }
                } else if(hidden){
                    mState=M_SEARCH; mStateT=2.2f; mChecked=false;
                } else {
                    float sp=54f+d*30f;
                    float dx=px-mX;
                    float step=Math.signum(dx)*Math.min(Math.abs(dx),sp*dt);
                    if(Math.abs(step)>0.01f) mFacing=step>0?1:-1;
                    mX+=step;
                    mWalkPhase+=Math.abs(step)/58f;
                    if(Math.abs(mX-px)<76f){
                        mFacing=px>=mX?1:-1;
                        mState=M_WINDUP; mStateT=1.10f;
                        sfx("windup");
                        msg("ОН ЗАМАХИВАЕТСЯ! Уклоняйся или отбегай!");
                    }
                }
                break;
            case M_SEARCH: {
                if(!hidden){ mState=M_STALK; mStateT=0f; break; }
                float dxBunk=340f-mX;
                if(Math.abs(dxBunk)>15f){
                    float step=Math.signum(dxBunk)*Math.min(Math.abs(dxBunk),(56f+d*22f)*dt);
                    if(Math.abs(step)>0.01f) mFacing=step>0?1:-1;
                    mX+=step; mWalkPhase+=Math.abs(step)/58f;
                } else {
                    mFacing=-1; // смотрит на полку слева
                    mStateT-=dt;
                    if(mStateT<=0){
                        if(rnd.nextFloat()<detectionChance()) monsterCatch();
                        else {
                            msg("Тьма наклоняется над полкой… и уходит к двери. Ты научился дышать тихо.");
                            mState=M_LEAVE; mLeaving=true;
                        }
                    }
                }
                break;
            }
            case M_WINDUP:
                mFacing=px>=mX?1:-1;
                mStateT-=dt;
                if(hidden){ mState=M_SEARCH; mStateT=2.2f; break; }
                if(Math.abs(mX-px)>120f||dodgeT>0.1f){
                    mDodgeCount++;
                    floatText(px,245,"УШЁЛ!",0xFF7BC47F);
                    if(mDodgeCount>=2){
                        msg("Он опускает компостер и медленно отступает к двери.");
                        mState=M_LEAVE; mLeaving=true;
                    } else {
                        msg("Успел уйти от замаха! Беги в купе — он готовит второй шаг.");
                        mState=M_STALK; mStateT=0.8f;
                        mX=Math.max(MIN_PX,Math.min(MAX_PX,mX-Math.signum(px-mX==0?1:px-mX)*42f));
                    }
                    break;
                }
                if(mStateT<=0){
                    mState=M_PUNCH; mStateT=0.45f;
                    monsterCatch();
                }
                break;
            case M_PUNCH:
                mFacing=px>=mX?1:-1;
                mStateT-=dt;
                if(mStateT<=0){ mState=M_LEAVE; mLeaving=true; }
                break;
            case M_LEAVE: {
                float targetX=(mLoc>=0?EXIT_X-10f:(px>500?908f:82f));
                float dxDoor=targetX-mX;
                if(Math.abs(dxDoor)>8f){
                    float step=Math.signum(dxDoor)*Math.min(Math.abs(dxDoor),82f*dt);
                    if(Math.abs(step)>0.01f) mFacing=step>0?1:-1;
                    mX+=step; mWalkPhase+=Math.abs(step)/58f;
                } else {
                    mState=M_COOLDOWN; mLeaving=false; mDodgeCount=0;
                    mCooldown=Math.max(36f,64f-d*24f);
                    mWagon=Math.min(WAGONS,wagon+2); mLoc=-1; mChecked=false; mEnterT=0;
                    sfx("door");
                }
                break;
            }
        }
    }

    void monsterCatch(){
        hp-=30; sanity=clamp(sanity-16); hurtT=0.7f; hidden=false;
        vibrateMs=120; shakeT=0.35f; screenFlashT=0.22f; screenFlashColor=0x66AA1111;
        setAnim("hurt",0.6f); sfx("monster_catch");
        floatText(px,240,"-30 ОН ПРОБИЛ БИЛЕТ",0xFFFF6E64);
        msg("Холодно, как речная вода. Он отходит — у тебя есть передышка.");
        mState=M_COOLDOWN; mLeaving=false; mChecked=false; mEnterT=0; mDodgeCount=0;
        mCooldown=Math.max(36f,64f-difficulty(wagon)*24f);
        mWagon=Math.min(WAGONS,wagon+2); mLoc=-1; mX=110;
        if(hp<=0) die("Контролёр догнал тебя ("+where()+") и пробил билет. От него прячься под полку или уходи.");
    }
    public int monsterDistance(){ return Math.abs(mWagon-wagon); }
    public void clearMoving(){ moving=false; vx=0; }

    // ---------- Сериализация активного забега (V2 + совместимость с V1) ----------
    private static String enc(String s){
        if(s==null||s.isEmpty()) return "-";
        StringBuilder sb=new StringBuilder();
        byte[] bytes=s.getBytes(StandardCharsets.UTF_8);
        for(byte b:bytes) sb.append(String.format("%02x", b&0xFF));
        return sb.toString();
    }
    private static String dec(String s){
        if(s==null||s.equals("-")) return "";
        byte[] bytes=new byte[s.length()/2];
        for(int i=0;i<bytes.length;i++) bytes[i]=(byte)Integer.parseInt(s.substring(i*2,i*2+2),16);
        return new String(bytes,StandardCharsets.UTF_8);
    }
    public String serializeRun(){
        if(!hasActiveRun) return "";
        StringBuilder sb=new StringBuilder();
        sb.append("V2|").append(scenario).append('|').append(wagon).append('|').append(startWagon).append('|')
          .append(comp).append('|').append(px).append('|').append(facing).append('|')
          .append(hp).append('|').append(sanity).append('|').append(stamina).append('|').append(battery).append('|')
          .append(food).append('|').append(med).append('|').append(batteries).append('|').append(ammo).append('|').append(keys).append('|')
          .append(enc(weapon)).append('|').append(weaponDmg).append('|').append(weaponDur).append('|').append(gun?1:0).append('|')
          .append(flashlight?1:0).append('|').append(hidden?1:0).append('|').append(doorLocked?1:0).append('|').append(barricaded?1:0).append('|')
          .append(memories).append('|').append(wagonsPassed).append('|').append(ticketsEarned).append('|')
          .append(mWagon).append('|').append(mLoc).append('|').append(mX).append('|').append(mTimer).append('|')
          .append(mEnterT).append('|').append(mCheckT).append('|').append(mChecked?1:0).append('|').append(mWarned?1:0).append('|')
          .append(mLeaving?1:0).append('|').append(mState).append('|').append(mCooldown).append('|').append(mStateT).append('|')
          .append(mWarnDur).append('|').append(mAppearances).append('|')
          .append(mFacing).append('|').append(mDodgeCount).append('|')
          .append(delayKind).append('|').append(delayWagons).append('|')
          .append(noise).append('|').append(graceT).append('|')
          .append(smoking?1:0).append('|').append(smokeNext).append('|').append(smokeLeftWagon).append('|').append(smokeRightWagon).append('|')
          .append(smokeLootDone?1:0).append('|').append(smokeRested?1:0).append('|').append(lastComp).append('|')
          .append(lastWagonType).append('|').append(directorPressure).append('|').append(backpackSpawned?1:0).append('|');
        boolean first=true;
        for(String ev:usedEvents){ if(!first)sb.append(','); first=false; sb.append(enc(ev)); }
        if(first) sb.append('-');
        sb.append('|');
        first=true;
        for(Wagon w:wagons.values()){
            if(!first) sb.append(';');
            first=false;
            sb.append(w.num).append(',').append(w.locked?1:0).append(',').append(w.unlocked?1:0).append(',')
              .append(w.visited?1:0).append(',').append(w.shortcut?1:0).append(',').append(w.anomaly).append(',')
              .append(w.type).append(',').append(w.mood).append(',').append(w.light);
            for(int c=0;c<4;c++) sb.append(',').append(w.decor[c]);
            for(int c=0;c<4;c++) sb.append(',').append(w.sign[c]);
            for(int c=0;c<4;c++) sb.append(',').append(w.passenger[c]);
            for(int c=0;c<4;c++) sb.append(',').append(w.doorDamage[c]);
            for(int c=0;c<4;c++) sb.append(',').append(w.compAction[c]);
            for(int c=0;c<4;c++) sb.append(',').append(w.compActionDone[c]?1:0);
            for(int c=0;c<4;c++) sb.append(',').append(w.compEventDone[c]?1:0);
            for(int c=0;c<4;c++) sb.append(',').append(w.chalk[c]?1:0);
            sb.append('#');
            for(int i=0;i<w.enemies.size();i++){
                Enemy e=w.enemies.get(i);
                if(i>0) sb.append(':');
                sb.append(e.loc).append('~').append(e.x).append('~').append(e.hp).append('~')
                  .append(e.maxHp).append('~').append(e.speed).append('~').append(e.dmg).append('~')
                  .append(e.dead?1:0).append('~').append(e.animState).append('~').append(e.stateT)
                  .append('~').append(e.facing);
            }
            sb.append('#');
            for(int i=0;i<w.loot.size();i++){
                Loot l=w.loot.get(i);
                if(i>0) sb.append(':');
                sb.append(l.comp).append('~').append(l.x).append('~').append(l.kind).append('~').append(l.taken?1:0);
            }
        }
        return sb.toString();
    }
    public boolean restoreRun(String data){
        if(data==null||(!data.startsWith("V2|")&&!data.startsWith("V1|"))) return false;
        boolean v2=data.startsWith("V2|");
        try{
            String[] p=data.split("\\|",-1); int i=1;
            scenario=Integer.parseInt(p[i++]); wagon=Integer.parseInt(p[i++]); startWagon=Integer.parseInt(p[i++]);
            comp=Integer.parseInt(p[i++]); px=Float.parseFloat(p[i++]); displayPx=px; facing=Integer.parseInt(p[i++]);
            hp=Float.parseFloat(p[i++]); sanity=Float.parseFloat(p[i++]); stamina=Float.parseFloat(p[i++]); battery=Float.parseFloat(p[i++]);
            dispHp=hp; ghostHp=hp; dispSanity=sanity; dispBattery=battery; dispStamina=stamina;
            food=Integer.parseInt(p[i++]); med=Integer.parseInt(p[i++]);
            batteries=v2?Integer.parseInt(p[i++]):1;
            ammo=Integer.parseInt(p[i++]); keys=Integer.parseInt(p[i++]);
            weapon=dec(p[i++]); weaponDmg=Integer.parseInt(p[i++]); weaponDur=Integer.parseInt(p[i++]); gun=p[i++].equals("1");
            flashlight=p[i++].equals("1"); hidden=p[i++].equals("1"); doorLocked=p[i++].equals("1"); barricaded=p[i++].equals("1");
            memories=Integer.parseInt(p[i++]); wagonsPassed=Integer.parseInt(p[i++]); ticketsEarned=Integer.parseInt(p[i++]);
            mWagon=Integer.parseInt(p[i++]); mLoc=Integer.parseInt(p[i++]); mX=Float.parseFloat(p[i++]); mTimer=Float.parseFloat(p[i++]);
            mEnterT=Float.parseFloat(p[i++]); mCheckT=Float.parseFloat(p[i++]); mChecked=p[i++].equals("1"); mWarned=p[i++].equals("1");
            mLeaving=p[i++].equals("1");
            if(v2){
                mState=Integer.parseInt(p[i++]); mCooldown=Float.parseFloat(p[i++]);
                mStateT=Float.parseFloat(p[i++]); mWarnDur=Float.parseFloat(p[i++]);
                mAppearances=Integer.parseInt(p[i++]);
                if(p.length>56){
                    mFacing=Integer.parseInt(p[i++]); mDodgeCount=Integer.parseInt(p[i++]);
                    delayKind=Integer.parseInt(p[i++]); delayWagons=Integer.parseInt(p[i++]);
                } else { mFacing=-1; mDodgeCount=0; delayKind=0; delayWagons=0; }
            } else { mState=M_COOLDOWN; mCooldown=45f; mFacing=-1; mDodgeCount=0; delayKind=0; delayWagons=0; }
            noise=Float.parseFloat(p[i++]); graceT=Float.parseFloat(p[i++]);
            smoking=p[i++].equals("1"); smokeNext=Integer.parseInt(p[i++]); smokeLeftWagon=Integer.parseInt(p[i++]); smokeRightWagon=Integer.parseInt(p[i++]);
            smokeLootDone=p[i++].equals("1"); smokeRested=p[i++].equals("1"); lastComp=Integer.parseInt(p[i++]);
            lastWagonType=Integer.parseInt(p[i++]); directorPressure=Integer.parseInt(p[i++]); backpackSpawned=p[i++].equals("1");
            usedEvents.clear();
            String u=p[i++];
            if(!u.equals("-")&&!u.isEmpty()) for(String e:u.split(",")) usedEvents.add(dec(e));
            wagons.clear();
            String ws=p[i++];
            if(!ws.isEmpty()){
                for(String wStr:ws.split(";")){
                    String[] parts=wStr.split("#",-1);
                    String[] f=parts[0].split(",");
                    int j=0;
                    Wagon w=new Wagon(Integer.parseInt(f[j++]));
                    w.locked=f[j++].equals("1"); w.unlocked=f[j++].equals("1"); w.visited=f[j++].equals("1");
                    w.shortcut=f[j++].equals("1"); w.anomaly=Integer.parseInt(f[j++]);
                    w.type=Integer.parseInt(f[j++]); w.mood=Integer.parseInt(f[j++]); w.light=Integer.parseInt(f[j++]);
                    for(int c=0;c<4;c++) w.decor[c]=Integer.parseInt(f[j++]);
                    for(int c=0;c<4;c++) w.sign[c]=Integer.parseInt(f[j++]);
                    for(int c=0;c<4;c++) w.passenger[c]=Integer.parseInt(f[j++]);
                    for(int c=0;c<4;c++) w.doorDamage[c]=Integer.parseInt(f[j++]);
                    for(int c=0;c<4;c++) w.compAction[c]=Integer.parseInt(f[j++]);
                    for(int c=0;c<4;c++) w.compActionDone[c]=f[j++].equals("1");
                    for(int c=0;c<4;c++) w.compEventDone[c]=f[j++].equals("1");
                    for(int c=0;c<4;c++) w.chalk[c]=f[j++].equals("1");
                    if(parts.length>1&&!parts[1].isEmpty()){
                        for(String es:parts[1].split(":")){
                            String[] ef=es.split("~");
                            Enemy e=new Enemy(Integer.parseInt(ef[0]),Float.parseFloat(ef[1]),Float.parseFloat(ef[2]),
                                Float.parseFloat(ef[4]),Float.parseFloat(ef[5]));
                            e.maxHp=Float.parseFloat(ef[3]); e.dead=ef[6].equals("1");
                            if(ef.length>8){ e.animState=Integer.parseInt(ef[7]); e.stateT=Float.parseFloat(ef[8]); }
                            if(ef.length>9){ e.facing=Integer.parseInt(ef[9])>=0?1:-1; }
                            w.enemies.add(e);
                        }
                    }
                    if(parts.length>2&&!parts[2].isEmpty()){
                        for(String ls:parts[2].split(":")){
                            String[] lf=ls.split("~");
                            Loot l=new Loot(Integer.parseInt(lf[0]),Float.parseFloat(lf[1]),lf[2]);
                            l.taken=lf[3].equals("1");
                            w.loot.add(l);
                        }
                    }
                    wagons.put(w.num,w);
                }
            }
            // Валидация и жёсткий clamp всех восстановленных полей (защита от битых сохранений).
            scenario=Math.max(0,Math.min(4,scenario));
            wagon=Math.max(1,Math.min(WAGONS,wagon));
            startWagon=Math.max(1,Math.min(WAGONS,startWagon));
            comp=Math.max(-1,Math.min(3,comp));
            px=Math.max(MIN_PX,Math.min(MAX_PX,px)); displayPx=px;
            facing=facing>=0?1:-1; lastFacing=facing;
            hp=Math.max(1f,Math.min(100f,hp));
            sanity=clamp(sanity); stamina=clamp(stamina); battery=clamp(battery);
            dispHp=hp; ghostHp=hp; dispSanity=sanity; dispBattery=battery; dispStamina=stamina;
            food=Math.max(0,food); med=Math.max(0,med); batteries=Math.max(0,batteries);
            ammo=Math.max(0,ammo); keys=Math.max(0,keys);
            mState=Math.max(M_COOLDOWN,Math.min(M_LEAVE,mState));
            mFacing=mFacing>=0?1:-1;
            mDodgeCount=Math.max(0,Math.min(2,mDodgeCount));
            if(delayKind<-1||delayKind>1) delayKind=0;
            delayWagons=Math.max(0,Math.min(10,delayWagons));
            if(cur()==null) genWagon(wagon);
            hasActiveRun=true; state=MENU;
            return true;
        }catch(Exception ex){
            wagons.clear(); hasActiveRun=false; state=MENU;
            scenario=0; wagon=20; comp=-1; hp=100f; sanity=100f; battery=85f;
            return false;
        }
    }
}
