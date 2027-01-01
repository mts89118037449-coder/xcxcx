package com.danil.trainhorror;

import java.nio.charset.StandardCharsets;
import java.util.*;

// Чистая логика игры без Android: её тестирует tests/TestMain.java и tools/BotTest.java,
// а рисует Render.java (единый список команд для телефона и офскрин-рендера).
public class Game {
    public static final int MENU=0, INTRO=1, PLAY=2, EVENT=3, END=4, HELP=5, JOURNAL=6, PAUSE=7, NOTE=8,
        DIALOGUE=9, SETTINGS=10, BACKPACK=11;
    public static final float EXIT_X=880f; // дверь выхода из купе справа, всегда видна
    public static final int WAGONS=30;
    public static final int COMPS=8; // 8 реальных дверей купе в каждом длинном вагоне (#38)
    public static final float WORLD_W=2400f; // ширина прокручиваемого коридора
    // Центры 8 одинаковых реальных дверей bg_corr_*.png (в мировых координатах 0..2400).
    public static final float[] DOOR_X={310f,555f,800f,1045f,1290f,1535f,1780f,2025f};
    public static final float LEFT_EXIT_X=95f, RIGHT_EXIT_X=2305f;
    public static final float FUSE_X=1168f;     // электрощиток на центральной стене
    public static final float SHORTCUT_X=1658f; // служебный переход между купе 6 и 7
    public static final float MIN_PX=75f, MAX_PX=925f;
    public static final float MIN_CORR_PX=95f, MAX_CORR_PX=2305f;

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
        // #8 Память поезда между забегами.
        public int[] chalkWagons={-1,-1,-1};
        public int[] chalkComps={-1,-1,-1};
        public int droppedWagon=-1;
        public String droppedKind="";
        public String playerHandwriting="";
        public int controllerMemory=0; // 0=нет, 1=прячется, 2=спешит, 3=держит свет
        // #21 Уроки смертей (навсегда пишутся в журнал, до 8 уникальных).
        public List<String> learnedHints=new ArrayList<>();
        public void addLearnedHint(String h){
            if(h==null||h.trim().isEmpty()) return;
            h=h.trim();
            if(!learnedHints.contains(h)){
                learnedHints.add(h);
                if(learnedHints.size()>8) learnedHints.remove(0);
            }
        }
        public void rememberChalk(int wNum, int cIdx){
            for(int k=0;k<3;k++) if(chalkWagons[k]==wNum&&chalkComps[k]==cIdx) return;
            chalkWagons[2]=chalkWagons[1]; chalkComps[2]=chalkComps[1];
            chalkWagons[1]=chalkWagons[0]; chalkComps[1]=chalkComps[0];
            chalkWagons[0]=wNum; chalkComps[0]=cIdx;
        }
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
            // Расширение 1.0+11 (#8, #21) — старые сохранения читаются с дефолтами.
            for(int k=0;k<3;k++) s.append(',').append(chalkWagons[k]).append(',').append(chalkComps[k]);
            s.append(',').append(droppedWagon).append(',').append(enc(droppedKind))
             .append(',').append(enc(playerHandwriting)).append(',').append(controllerMemory);
            StringBuilder hs=new StringBuilder();
            for(int k=0;k<learnedHints.size();k++){
                if(k>0) hs.append(';');
                hs.append(enc(learnedHints.get(k)));
            }
            s.append(',').append(hs.length()==0?"-":hs.toString());
            return s.toString();
        }
        public static Meta parse(String str){
            Meta m=new Meta(); if(str==null||str.isEmpty())return m;
            try{
                String[] p=str.split(",",-1); int i=0;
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
                if(i+5<p.length){
                    for(int k=0;k<3;k++){
                        m.chalkWagons[k]=Integer.parseInt(p[i++]);
                        m.chalkComps[k]=Integer.parseInt(p[i++]);
                    }
                }
                if(i<p.length) m.droppedWagon=Integer.parseInt(p[i++]);
                if(i<p.length) m.droppedKind=dec(p[i++]);
                if(i<p.length) m.playerHandwriting=dec(p[i++]);
                if(i<p.length) m.controllerMemory=Integer.parseInt(p[i++]);
                if(i<p.length){
                    String hs=p[i++];
                    if(!hs.equals("-")&&!hs.isEmpty()){
                        for(String encH:hs.split(";")){
                            String dh=dec(encH);
                            if(!dh.isEmpty()) m.addLearnedHint(dh);
                        }
                    }
                }
                m.tickets=Math.max(0,m.tickets); m.runs=Math.max(0,m.runs);
                m.wins=Math.max(0,m.wins); m.deaths=Math.max(0,m.deaths);
                for(int k=0;k<4;k++) m.upgrades[k]=Math.max(0,Math.min(3,m.upgrades[k]));
                for(int k=0;k<5;k++) m.truth[k]=Math.max(0,Math.min(5,m.truth[k]));
                m.chosenKeepsake=Math.max(-1,Math.min(4,m.chosenKeepsake));
                m.lastDeathWagon=Math.max(-1,Math.min(WAGONS,m.lastDeathWagon));
                m.droppedWagon=Math.max(-1,Math.min(WAGONS,m.droppedWagon));
                m.controllerMemory=Math.max(0,Math.min(3,m.controllerMemory));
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
        public int animState=E_APPEAR, prevAnimState=E_APPEAR;
        public int facing=-1;
        public float stateT=0.65f, walkPhase=0f, noticeT=0f, moveBlend=0f, blendT=0f, lureT=0f, lureX=500f;
        // 1.0+12: типы врагов (#40) и боевые состояния (#44).
        // kind: 0=обычный сталкер, 1=тварь на верхней полке, 2=ложный пассажир, 3=тварь на багажной полке
        public int kind=0;
        public boolean sleeping=false, disguised=false, onRack=false;
        public float guardT=0f, bleedT=0f, attackDur=0.28f;
        public void setAnimState(int st, float stT){
            if(st!=animState){ prevAnimState=animState; animState=st; blendT=0.14f; }
            stateT=stT;
        }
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
        public int type=0, mood=0, light=0, theme=0;
        public boolean fuseBroken=false, fuseFixed=false;
        public int[] decor=new int[COMPS];
        public int[] sign=new int[COMPS];
        public int[] passenger=new int[COMPS];
        public int[] doorDamage=new int[COMPS];
        public int[] compAction=new int[COMPS];
        public boolean[] compActionDone=new boolean[COMPS];
        public List<Loot> loot=new ArrayList<>();
        public boolean[] compEventDone=new boolean[COMPS];
        public boolean[] chalk=new boolean[COMPS];
        public boolean[] oldChalk=new boolean[COMPS];
        public boolean[] justLeft=new boolean[COMPS];
        public boolean[] noteContinued=new boolean[COMPS];
        public boolean[] teaDone=new boolean[COMPS];
        // 1.0+12: запертые купе с объяснением, стук, осмотр окна, живые сюжетные NPC (#30, #38, #39, #42).
        public boolean[] compLocked=new boolean[COMPS];
        public boolean[] knocked=new boolean[COMPS];
        public boolean[] windowChecked=new boolean[COMPS];
        public int[] npcIdx=new int[COMPS];
        public boolean[] npcTalked=new boolean[COMPS];
        public boolean[] npcTraded=new boolean[COMPS];
        public boolean doorStuck=false;
        Wagon(int n){
            num=n;
            Arrays.fill(npcIdx,-1);
        }
    }
    // Единая цель взаимодействия (#30, #31, #33, #39).
    public static class Target {
        public static final int T_NONE=0, T_HIDE_TOGGLE=1, T_SMOKE_RIGHT=2, T_SMOKE_LEFT=3, T_SMOKE_REST=4,
            T_COMBAT=5, T_LOOT=6, T_EXIT_COMP=7, T_HIDE=8, T_BUNK_LURKER=9, T_NPC=10, T_TEA=11,
            T_COMP_ACT=12, T_WINDOW=13, T_NOTE=14, T_TOOL_BELT=15, T_TOOL_BOTTLE=16,
            T_RIGHT_EXIT=17, T_LEFT_EXIT=18, T_FUSE=19, T_SHORTCUT=20, T_DOOR=21;
        public int kind=T_NONE, idx=-1, style=0;
        public float x=0f;
        public String label="ДЕЙСТВИЕ";
        public boolean disabled=false;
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
    public float attackDur=0.40f;
    public int heroSpamCount=0;
    public float camX=0f; // плавная камера прокручиваемого 8-дверного коридора
    public float breathReserve=100f; // конечный запас дыхания (#34)
    public boolean holdingBreath=false;
    public float breathExhaustT=0f;
    public String queuedBtnId=null; // буфер нажатий во время переходов (#27)
    public float queuedBtnT=0f;
    public int activeNpcComp=-1; // открытый диалог NPC (#42)
    public String dialogueText="";
    public boolean dialogueAskedHint=false;
    public float destX=-1, blockT=0, dodgeT=0, dodgeCd=0, breathT=0; public boolean destAction=false;
    public int pendingTargetKind=Target.T_NONE, pendingTargetIdx=-1;
    public boolean moving=false; public float moveT=0;
    public float vx=0, visualTilt=0, stepDustT=0, stepSfxT=0;
    public int dodgeDir=1; public float dodgeGhostX=500;

    // Погода за окном (#14).
    public static final int W_SNOW=0, W_RAIN=1, W_TUNNEL=2, W_STATION=3;
    public int weather=W_SNOW;
    public float weatherT=36f, stationFlashT=0f;

    // Тело героя как система (#15).
    public float cold=0f, hunger=0f;
    public boolean bleeding=false, limp=false, hurtHand=false;
    public float bleedParticleT=0f, breathVaporT=0f;

    // Подручный предмет (#18): "", "bottle", "belt", "rod", "glass".
    public String tool="";

    // Режиссёр страха (#6).
    public int fearHideCount=0, fearRushCount=0;
    public float fearLightSec=0f;
    public boolean fearHideWarned=false, fearRushWarned=false, fearLightWarned=false;

    // Живой поезд (#7), отношения и выборы (#10, #17, #11), тихие моменты (#22).
    public float livingTrainT=18f;
    public int passTrust=0, passFear=0, passGrudge=0;
    public int helpedCount=0, stoleCount=0, abandonedCount=0;
    public int hidTotalCount=0, mostHiddenWagon=-1;
    public float keptLightOffSec=0f, quietMomentT=0f;
    public String lastDeathLesson="";
    public boolean wagonVisitedAnyComp=false;

    // Визуальные/тактильные подсказки звука (#9 — равенство без наушников).
    public float soundCueT=0f;
    public int soundCueDir=0, soundCueColor=0xFFE8B34B;
    public String soundCueLabel="";

    // Плавное смешивание поз и физические переходы (idle <-> walk, hide climb, pickup, door).
    public float moveBlend=0f, mMoveBlend=0f;
    public float hideBlend=0f; public int hideDir=0; public float hideStartX=228f;
    public float pickupBlend=0f; public String pickupKind=""; public float pickupSrcX=500f;
    public float idleTimer=0f, glanceT=0f; public int glanceDir=-1;

    // Отклик кнопок (#3) и замер производительности (#24).
    public String pressedId=null, bounceId=null;
    public int pressedBtnStyle=0;
    public float btnPressT=0f, btnBounceT=0f, btnFlashT=0f;
    public float avgFrameMs=0f; public long coldStartMs=0L;

    // Сцены дверей и аномалий
    public float doorOpenT=0; public int doorOpenIdx=-1; public String transitionLabel="";
    public float doorAnimT=0f, doorAnimDur=0.60f; public int doorAnimKind=-1, doorAnimTarget=0;
    public float lockedRattleT=0f; public int lockedRattleIdx=-1;
    public float anomalyPulseT=0f, anomalyDoorT=0f; public int anomalyDoorIdx=-1;

    // Анимации UI, записок-свитков и переходов
    public float screenFlashT=0; public int screenFlashColor=0xFFFFFFFF;
    public float screenAnimT=0.3f, hintAnimT=0f; public String lastObj="";
    public float noteAnim=0f; public boolean noteClosing=false;
    public String noteTitle="", noteBody="";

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
    public int lastWagonType=-1, lastWagonTheme=-1;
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

    public float minPx(){ return (comp<0&&!smoking)?MIN_CORR_PX:MIN_PX; }
    public float maxPx(){ return (comp<0&&!smoking)?MAX_CORR_PX:MAX_PX; }
    public float centerWorldX(){ return (comp<0&&!smoking)?WORLD_W*0.5f:500f; }
    public void snapCamera(){
        if(comp<0&&!smoking) camX=Math.max(0f,Math.min(WORLD_W-1280f,displayPx-640f));
        else camX=0f;
    }

    public void startRun(){
        scenario=rnd.nextInt(5);
        wagons.clear(); comp=-1; px=310f; displayPx=310f; facing=1; lastFacing=1; camX=0f;
        vx=0; visualTilt=0; moving=false; moveT=0; destX=-1; pendingAttack=false;
        pendingTargetKind=Target.T_NONE; pendingTargetIdx=-1;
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
        breathReserve=100f; holdingBreath=false; breathExhaustT=0f; breathT=0f;
        queuedBtnId=null; queuedBtnT=0f; activeNpcComp=-1; dialogueText=""; dialogueAskedHint=false;
        heroSpamCount=0; attackDur=0.40f;
        smoking=false; smokeNext=-1; smokeLeftWagon=0; smokeRightWagon=0; smokeLootDone=false; smokeRested=false;
        noise=0; backpackSpawned=false; endingChoice=false; trueEnding=false; lastWagonType=-1; lastWagonTheme=-1;
        usedEvents.clear(); usedNotes.clear(); delayKind=0; delayWagons=0; dodgeCd=0f;
        floats.clear(); particles.clear(); ripples.clear(); flyingIcons.clear(); sounds.clear();
        doorOpenT=0; doorOpenIdx=-1; doorAnimT=0; doorAnimKind=-1; lockedRattleT=0; lockedRattleIdx=-1;
        transitionLabel=""; screenFlashT=0; attackOffsetX=0;
        noteAnim=0; noteClosing=false; noteTitle=""; noteBody="";
        mWagon=Math.min(WAGONS, wagon+6); mLoc=-1; mX=110; mTimer=0; mEnterT=0; mCheckT=0;
        mChecked=false; mWarned=false; mLeaving=false; mFacing=-1; mDodgeCount=0;
        mState=M_COOLDOWN; mCooldown=52f; mStateT=0f; mWarnDur=9.0f; mWalkPhase=0f; mAppearances=0; lastWarnLeadSec=0f;
        graceT=12f;
        // Сброс систем 1.0+11.
        weather=rnd.nextBoolean()?W_SNOW:W_RAIN; weatherT=34f; stationFlashT=0f;
        cold=0f; hunger=0f; bleeding=false; limp=false; hurtHand=false; tool="";
        fearHideCount=0; fearRushCount=0; fearLightSec=0f;
        fearHideWarned=false; fearRushWarned=false; fearLightWarned=false;
        livingTrainT=18f; passTrust=0; passFear=0; passGrudge=0;
        helpedCount=0; stoleCount=0; abandonedCount=0; hidTotalCount=0; mostHiddenWagon=-1;
        keptLightOffSec=0f; quietMomentT=0f; lastDeathLesson=""; wagonVisitedAnyComp=false;
        soundCueT=0f; soundCueDir=0; soundCueLabel="";
        moveBlend=0f; mMoveBlend=0f; hideBlend=0f; hideDir=0; hideStartX=228f;
        pickupBlend=0f; pickupKind=""; idleTimer=0f; glanceT=0f;
        pressedId=null; bounceId=null; btnPressT=0f; btnBounceT=0f; btnFlashT=0f;
        // #8 Контролёр помнит привычку из прошлого забега (тонкий намёк).
        if(meta.controllerMemory==1) fearHideCount=1;
        else if(meta.controllerMemory==2) fearRushCount=1;
        else if(meta.controllerMemory==3) fearLightSec=35f;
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
        do{ w.theme=rnd.nextInt(Content.CARRIAGE_THEMES.length); }while(w.theme==lastWagonTheme);
        lastWagonTheme=w.theme;
        w.mood=rnd.nextInt(Content.WAGON_MOODS.length);
        w.light=rnd.nextInt(Content.WAGON_LIGHT.length);
        List<Integer> pool=new ArrayList<>();
        for(int i=0;i<Content.COMP_DECOR.length;i++) pool.add(i);
        Collections.shuffle(pool,rnd);
        for(int c=0;c<COMPS;c++){
            w.decor[c]=pool.get(c%pool.size());
            w.sign[c]=(w.decor[c]+c*3)%Content.COMP_SIGNS.length;
            w.passenger[c]=(w.decor[c]+c*5)%Content.COMP_PASSENGER.length;
            w.doorDamage[c]=rnd.nextInt(4);
            w.compAction[c]=(w.decor[c]+c)%6;
        }
        // 2-3 живых сюжетных NPC на вагон (#42).
        List<Integer> npcSlots=new ArrayList<>();
        for(int c=0;c<COMPS;c++) npcSlots.add(c);
        Collections.shuffle(npcSlots,rnd);
        int npcCount=2+(num%2==0?1:0);
        for(int ni=0;ni<npcCount&&ni<4;ni++){
            int cSlot=npcSlots.get(ni);
            w.npcIdx[cSlot]=(num+ni)%4;
        }
        // 1-2 запертые двери купе с понятными причинами (не закрывают ключевое купе!).
        if(num!=startWagon){
            int lockCount=1+(rnd.nextFloat()<0.45f?1:0);
            for(int li=0;li<lockCount;li++){
                int cSlot=npcSlots.get(COMPS-1-li);
                w.compLocked[cSlot]=true;
            }
            w.fuseBroken=(rnd.nextFloat()<0.45f);
        }
        float d=difficulty(num);
        int press=director();
        if(rnd.nextFloat()<0.25f+d*0.45f){
            w.anomaly=rnd.nextInt(Content.ANOMALIES.length);
            meta.seenWagonType[w.anomaly]=true;
        }
        w.locked = num>1 && rnd.nextFloat()<0.18f+d*0.26f;
        if(w.locked) ensureLockedKey(w);
        float scChance=meta.chosenKeepsake==4?0.42f:0.24f;
        w.shortcut = (meta.runs>=2 || meta.chosenKeepsake==4) && rnd.nextFloat()<scChance;
        int enemies=(int)Math.round(d*2.8f)+(press>0?1:0)-(press<0&&rnd.nextBoolean()?1:0);
        enemies=Math.max(num>=28?0:1, Math.min(3,enemies));
        if(num==startWagon) enemies=0;
        for(int i=0;i<enemies;i++){
            int roll=rnd.nextInt(10);
            int loc; float ex; int ekind=0;
            boolean sleeping=false, disguised=false, onRack=false;
            if(roll<3){
                // Коридорный сталкер
                loc=-1; ekind=0; ex=720+rnd.nextInt(1280);
            } else if(roll<5){
                // Тварь на багажной полке в коридоре (#40)
                loc=-1; ekind=3; onRack=true; ex=680+rnd.nextInt(1320);
            } else if(roll<8){
                // Тварь на верхней полке в купе (#40)
                loc=unlockedCompFor(w); ekind=1; sleeping=true; ex=250f;
            } else {
                // Ложный пассажир в купе (#40)
                loc=unlockedCompFor(w); ekind=2; disguised=true; ex=590f;
                w.npcIdx[loc]=-1; // не смешиваем с живым NPC
            }
            float hpE=28+d*38+(press>0?8:0)+(ekind==3?-6:0);
            for(Enemy prev:w.enemies) if(prev.loc==loc&&Math.abs(prev.x-ex)<82) ex=Math.min(loc<0?MAX_CORR_PX-80f:860f,ex+96f);
            Enemy en=new Enemy(loc, ex, hpE, 48+d*42, 10+d*11);
            en.kind=ekind; en.sleeping=sleeping; en.disguised=disguised; en.onRack=onRack;
            en.animState=(sleeping||disguised||onRack)?E_IDLE:E_APPEAR;
            en.stateT=(sleeping||disguised||onRack)?0f:0.65f;
            en.facing=ex>px?-1:1;
            w.enemies.add(en);
        }
        float lootChance=0.38f+(press<0?0.18f:0)-(press>0?0.10f:0);
        String[] kinds={"battery","food","med","weapon","battery","food"};
        for(int c=0;c<COMPS;c++){
            if(rnd.nextFloat()<lootChance)
                w.loot.add(new Loot(c,220+rnd.nextInt(520),kinds[rnd.nextInt(kinds.length)]));
            if(rnd.nextFloat()<0.12f)
                w.loot.add(new Loot(c,300+rnd.nextInt(420),"memory"));
            if(rnd.nextFloat()<0.04f+d*0.025f)
                w.loot.add(new Loot(c,300+rnd.nextInt(420), gun?"ammo":"gun"));
        }
        // 1-2 находки прямо в длинном коридоре (оживляют пространство #39).
        if(rnd.nextFloat()<0.75f){
            w.loot.add(new Loot(-1, 560+rnd.nextInt(1420), kinds[rnd.nextInt(kinds.length)]));
        }
        if(w.anomaly==2){
            w.loot.add(new Loot(unlockedCompFor(w), 380+rnd.nextInt(320), rnd.nextBoolean()?"med":"battery"));
        }
        // #18 Подручные предметы поезда (бутылка, ремень, штанга, осколок).
        if(rnd.nextFloat()<0.52f){
            String[] tools={"bottle","belt","rod","glass"};
            w.loot.add(new Loot(unlockedCompFor(w), 240+rnd.nextInt(480), tools[rnd.nextInt(tools.length)]));
        }
        // #8 Память поезда: старые метки мелом и оброненный предмет из прошлых забегов.
        for(int k=0;k<3;k++){
            if(meta.chalkWagons[k]==num&&meta.chalkComps[k]>=0&&meta.chalkComps[k]<COMPS){
                w.chalk[meta.chalkComps[k]]=true;
                w.oldChalk[meta.chalkComps[k]]=true;
            }
        }
        if(meta.droppedWagon==num&&meta.droppedKind!=null&&!meta.droppedKind.isEmpty()){
            w.loot.add(new Loot(unlockedCompFor(w), 460f, meta.droppedKind));
        }
        if(num==startWagon && meta.lastDeathWagon>0 && !backpackSpawned){
            w.loot.add(new Loot(unlockedCompFor(w),500,"backpack")); backpackSpawned=true;
        }
        return w;
    }

    private int unlockedCompFor(Wagon w){
        List<Integer> open=new ArrayList<>();
        for(int c=0;c<COMPS;c++) if(!w.compLocked[c]) open.add(c);
        return open.isEmpty()?0:open.get(rnd.nextInt(open.size()));
    }

    private void ensureLockedKey(Wagon w) {
        if (w == null || !w.locked || w.unlocked || keys != 0) return;
        for (Loot l : w.loot) {
            if (!l.taken && "key".equals(l.kind)) {
                if (l.comp >= 0 && w.compLocked[l.comp]) w.compLocked[l.comp] = false;
                return;
            }
        }
        int c = unlockedCompFor(w);
        w.loot.add(new Loot(c, 320 + rnd.nextInt(360), "key"));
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
        hideBlend=0f; hideDir=0; holdingBreath=false; breathExhaustT=0f;
        snapCamera();
        transitionT=0.52f; transitionLabel="КУРИЛКА · "+smokeLeftWagon+" - "+smokeRightWagon;
        setAnim("door",0.52f); sfx("door"); saveDirty=true;
        quietMomentT=Math.max(quietMomentT,6.0f);
        banner("Курилка между вагонами "+smokeLeftWagon+" и "+smokeRightWagon+". Безопасно.");
        msg("Передохни: здесь тепло и не тронут. Забег сохранён.");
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
        int prevWagon=wagon;
        wagon=num; comp=-1; smoking=false; hidden=false; hideBlend=0f; hideDir=0; doorLocked=false; barricaded=false;
        holdingBreath=false; breathExhaustT=0f; activeNpcComp=-1;
        mLeaving=false; mEnterT=0; mCheckT=0; mWarned=false;
        snapCamera();
        transitionT=0.48f; transitionLabel="ВАГОН "+num;
        Wagon w=genWagon(num);
        ensureLockedKey(w);
        // Сброс появления врагов при входе в новый вагон.
        for(Enemy e:w.enemies) if(!e.dead&&e.loc==-1&&!e.onRack){ e.setAnimState(E_APPEAR,0.65f); }
        if(w.anomaly>=0){ anomalyPulseT=2.2f; if(w.anomaly==0||w.anomaly==4){ anomalyDoorIdx=rnd.nextInt(COMPS); anomalyDoorT=1.4f; } }
        // #15 Голод растёт между вагонами; #6 спешка запоминается режиссёром страха.
        if(prevWagon!=num){
            hunger=clamp(hunger+4f);
            if(!wagonVisitedAnyComp&&wagonsPassed>0){
                fearRushCount++;
                if(fearRushCount>=3){
                    w.doorStuck=true;
                    if(!fearRushWarned){
                        fearRushWarned=true;
                        msg("Поезд не любит спешку — следующие двери начинают заедать.");
                    }
                }
            }
            wagonVisitedAnyComp=false;
            // #17 Доверие/обида пассажиров срабатывают через вагоны!
            if(passTrust>=2&&w.locked&&!w.unlocked){
                w.unlocked=true; passTrust-=2;
                floatText(px,255,"ПАССАЖИР ОТКРЫЛ ДВЕРЬ",0xFF7CE08A);
                msg("Пассажир, которому ты помог, тихо отпирает тамбур изнутри!");
            } else if(passTrust>=1&&mState==M_COOLDOWN&&mCooldown<14f){
                msg("Кто-то шепчет из купе: «Он скоро войдёт — береги фонарь».");
            } else if(passGrudge>=2){
                passGrudge-=2; noise+=1.2f; w.doorStuck=true;
                floatText(px,255,"ТЕБЯ УЗНАЛИ!",0xFFFF6E64);
                msg("Тебя запомнили по прошлому вагону — дверь захлопывают прямо перед носом!");
            }
        }
        // Смена погоды при переходе с небольшой вероятностью.
        if(prevWagon!=num&&rnd.nextFloat()<0.35f) cycleWeather();
        saveDirty=true;
        if(!w.visited){
            w.visited=true;
            if(num==1) sfx("horn");
            banner("Вагон "+num+" — "+Content.CARRIAGE_THEMES[w.theme]+". "+Content.CARRIAGE_THEME_DESC[w.theme]+".");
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
        if(fearHideCount>=3) c+=0.06f; // #6 режиссёр страха: проверяет полки внимательнее
        c-=meta.upgrades[1]*0.04f;
        if(meta.verbs[2]) c-=0.10f;
        if(holdingBreath&&breathReserve>0f) c-=0.20f;
        if(breathExhaustT>0f) c+=0.34f; // шумный судорожный вдох выдаёт игрока!
        if(doorLocked) c-=0.08f;
        if(barricaded) c-=0.15f;
        if(meta.chosenKeepsake==scenario) c-=0.05f;
        if(!(flashlight&&battery>0)&&holdingBreath&&breathReserve>0f) c*=0.45f; // темно + не дышишь = почти незаметен
        return Math.max(0.02f,Math.min(0.92f,c));
    }

    // ---------- Живой отклик кнопок (#3) ----------
    public void onButtonDownVisual(String id, int style, boolean disabled){
        pressedId=id; pressedBtnStyle=style; bounceId=id;
        btnPressT=1f; btnFlashT=0.16f;
        if(disabled){ sfx("no"); vibrateMs=Math.max(vibrateMs,14); return; }
        if(style==2){ sfx("ui_combat"); vibrateMs=Math.max(vibrateMs,26); }
        else if(style==1){ sfx("ui_main"); vibrateMs=Math.max(vibrateMs,20); }
        else if("sec".equals(id)){ sfx("ui_toggle"); vibrateMs=Math.max(vibrateMs,15); }
        else { sfx("ui_soft"); vibrateMs=Math.max(vibrateMs,12); }
    }
    public void onButtonUpVisual(){
        if(pressedId!=null){
            bounceId=pressedId;
            pressedId=null;
            btnBounceT=0.18f;
        }
        btnPressT=0f;
    }

    // ---------- Контекстные хелперы 3-кнопочного HUD ----------
    public boolean anyWindupHere(){
        if(cur()!=null){
            for(Enemy e:cur().enemies) if(!e.dead&&e.loc==comp&&e.animState==E_WINDUP) return true;
        }
        return mWagon==wagon&&mLoc==comp&&mState==M_WINDUP;
    }
    public float nearestEnemyDist(){
        Enemy e=nearestEnemy(); return e==null?9999f:Math.abs(e.x-px);
    }
    public boolean isClassicComp(){
        Wagon w=cur(); if(w==null||comp<0) return false;
        int d=w.decor[comp];
        return d==1||d==2||d==7;
    }
    public float nightDepth(){
        return Math.max(0f,Math.min(1f,((WAGONS-wagon)/29f)*0.7f+Math.min(1f,time/420f)*0.3f));
    }
    public void cycleWeather(){
        int prev=weather;
        int r=rnd.nextInt(10);
        weather=r<4?W_SNOW:(r<7?W_RAIN:(r<9?W_TUNNEL:W_STATION));
        if(weather==prev) weather=(weather+1)%4;
        weatherT=30f+rnd.nextFloat()*18f;
        if(weather==W_STATION){
            stationFlashT=10f;
            sfx("bell");
            recordSoundCue(1,"ПЕРЕЕЗД",0xFFFFC95C,"bell");
            msg("За окном проносится станция... Поезд не останавливается.");
        } else if(weather==W_TUNNEL){
            msg("Тоннель глотает свет из окон — теперь решает фонарь.");
        }
    }
    public void recordSoundCue(int dir, String label, int color, String sfxId){
        soundCueDir=dir; soundCueLabel=label; soundCueColor=color; soundCueT=2.4f;
        if(sfxId!=null&&!sfxId.isEmpty()) sfx(sfxId);
        vibrateMs=Math.max(vibrateMs, dir==0?18:24);
    }
    public String senseCue(){
        if(state!=PLAY) return "";
        if(smoking) return "ТАБАК И ТЕПЛО";
        if(monsterWarningLevel()>0.2f||mState==M_WARNING) return "ОЗОН И РЕЧНОЙ ХОЛОД";
        Wagon w=cur(); if(w==null) return "";
        if(comp<0){
            if(w.fuseBroken&&!w.fuseFixed&&Math.abs(FUSE_X-px)<115f) return "ЗАПАХ ГАРИ ОТ ЩИТКА";
            for(Enemy e:w.enemies) if(!e.dead&&e.loc==-1&&e.onRack&&Math.abs(e.x-px)<220f) return "ШОРОХ НА ПОЛКЕ СВЕРХУ";
            for(int i=0;i<COMPS;i++){
                if(Math.abs(DOOR_X[i]-px)<90f){
                    for(Enemy e:w.enemies) if(!e.dead&&e.loc==i) return "ЗАПАХ ГНИЛИ ЗА ДВЕРЬЮ";
                    if(w.npcIdx[i]>=0) return "ГОЛОС ИЗ КУПЕ";
                    if(w.justLeft[i]) return "ЧУЖИЕ ДУХИ ВНУТРИ";
                    if(w.decor[i]==4||w.decor[i]==15) return "ГАРЬ И ЗОЛА";
                }
            }
            if(px>RIGHT_EXIT_X-180f) return "СКВОЗНЯК И СНЕГ";
            if(px<LEFT_EXIT_X+180f) return "ДЫМ ИЗ КУРИЛКИ";
            return "";
        }
        if(bleeding) return "ЗАПАХ КРОВИ";
        for(Enemy e:w.enemies) if(!e.dead&&e.loc==comp&&e.sleeping) return "ХРИП НА ВЕРХНЕЙ ПОЛКЕ";
        for(Enemy e:w.enemies) if(!e.dead&&e.loc==comp&&e.disguised) return "ПАССАЖИР НЕ ДЫШИТ";
        if(isClassicComp()&&!w.teaDone[comp]) return "ГОРЯЧИЙ ЧАЙ";
        if(w.justLeft[comp]) return "ДУХИ · КТО-ТО ВЫШЕЛ";
        if(w.decor[comp]==4||w.decor[comp]==15) return "ГАРЬ И ПЕПЕЛ";
        return "";
    }
    public int senseColor(){
        if(monsterWarningLevel()>0.2f||mState==M_WARNING) return 0xFFA8D8FF;
        if(smoking) return 0xFF9FE4D6;
        if(bleeding) return 0xFFFF6E64;
        String s=senseCue();
        if(s.contains("ГНИЛ")) return 0xFFFF7A70;
        if(s.contains("ЧАЙ")) return 0xFFFFC95C;
        if(s.contains("ДУХИ")) return 0xFFF2B8C6;
        return 0xFFD8D0C0;
    }

    public Enemy nearestEnemy(){
        Enemy near=null; float bd=1e9f;
        if(cur()!=null){
            for(Enemy e:cur().enemies) if(!e.dead&&e.loc==comp&&!e.sleeping&&!e.disguised&&!e.onRack&&Math.abs(e.x-px)<bd){
                bd=Math.abs(e.x-px); near=e;
            }
        }
        return near;
    }
    public boolean combatActive(){
        if(smoking||hidden||hideDir!=0) return false;
        Enemy e=nearestEnemy();
        if(e==null) return false;
        return comp>=0 || Math.abs(e.x-px)<=460f;
    }
    public boolean nearEscapeDoor(){
        if(comp>=0) return px>EXIT_X-180f;
        if(px>=RIGHT_EXIT_X-180f||px<=LEFT_EXIT_X+180f) return true;
        for(int i=0;i<COMPS;i++) if(Math.abs(DOOR_X[i]-px)<120f) return true;
        return false;
    }
    public float weaponReach(){
        if("Труба".equals(weapon)||"Штанга".equals(weapon)) return 175f;
        if("Топор".equals(weapon)||"Гаечный ключ".equals(weapon)) return 165f;
        if("Нож".equals(weapon)||"Осколок".equals(weapon)) return 138f;
        return 134f;
    }
    public String secButtonLabel(){
        if(hidden||hideDir>0){
            if(breathExhaustT>0f) return "ВДОХ! "+(int)Math.ceil(breathReserve)+"%";
            if(holdingBreath) return (breathReserve<30f?"ВЫДОХНИ! ":"НЕ ДЫШУ · ")+(int)Math.ceil(breathReserve)+"%";
            return "НЕ ДЫШАТЬ · "+(int)Math.ceil(breathReserve)+"%";
        }
        if(combatActive()||(mWagon==wagon&&mLoc==comp&&mState==M_WINDUP)){
            if(anyWindupHere()){
                if(dodgeCd<=0&&stamina>=16) return "УКЛОН.";
                return "БЛОК";
            }
            if("bottle".equals(tool)) return "БУТЫЛКА";
            if(nearEscapeDoor()&&stamina>=10) return "ХЛОПНУТЬ";
            if(dodgeCd<=0&&stamina>=16) return "УКЛОН.";
            return "БЛОК";
        }
        if(battery<=14f&&batteries>0) return "БАТАР. x"+batteries;
        boolean lit=flashlight&&battery>0;
        return lit?"СВЕТ ВКЛ":"СВЕТ ВЫКЛ";
    }
    public int secButtonStyle(){
        if(hidden||hideDir>0){
            if(breathExhaustT>0f) return 2;
            if(holdingBreath) return breathReserve<30f?2:3;
            return 0;
        }
        if(combatActive()||(mWagon==wagon&&mLoc==comp&&mState==M_WINDUP)){
            if(anyWindupHere()) return 2;
            if("bottle".equals(tool)||nearEscapeDoor()) return 1;
            return 0;
        }
        if(battery<=14f&&batteries>0) return 1;
        return (flashlight&&battery>0)?1:0;
    }
    public boolean secButtonDisabled(){
        if(hidden||hideDir>0) return breathExhaustT>0f;
        if(combatActive()||(mWagon==wagon&&mLoc==comp&&mState==M_WINDUP)) return stamina<8;
        if(battery<=14f&&batteries>0) return false;
        boolean lit=flashlight&&battery>0;
        return !lit&&battery<=0&&batteries<=0;
    }
    public void slamDoorCombat(){
        Enemy near=nearestEnemy();
        if(near==null||stamina<10){ setAnim("no",0.3f); sfx("no"); msg("Некого или нет сил хлопнуть дверью."); return; }
        stamina-=10; sfx("door"); shakeT=0.22f; vibrateMs=55;
        near.hp-=12; near.staggerT=1.5f; near.windup=0; near.setAnimState(E_STAGGER,1.5f); near.flashT=0.35f;
        near.vx+=(near.x>=px?1:-1)*360f;
        burst(near.x,490,0xFFE8B34B,12);
        floatText(near.x,225,"ХЛОП! -12",0xFFFFC95C);
        msg("Ты захлопываешь дверь прямо перед его лицом — он оглушён!");
        if(near.hp<=0){ near.dead=true; near.deathT=0.85f; near.setAnimState(E_DEATH,0.85f); floatText(near.x,190,"УБИТ",0xFFFF6E64); }
    }
    public void pressSecondary(){
        if(state!=PLAY) return;
        if(hidden||hideDir>0){ holdBreath(); return; }
        if(combatActive()||(mWagon==wagon&&mLoc==comp&&mState==M_WINDUP)){
            if(!anyWindupHere()&&"bottle".equals(tool)){ useTool(); return; }
            if(!anyWindupHere()&&nearEscapeDoor()&&stamina>=10&&nearestEnemy()!=null&&nearestEnemyDist()<195f){ slamDoorCombat(); return; }
            if(dodgeCd<=0&&stamina>=16){
                Enemy near=nearestEnemy();
                int dir=(mWagon==wagon&&mLoc==comp&&mState==M_WINDUP)?(mX>px?-1:1):(near!=null?(near.x>px?-1:1):-facing);
                dodge(dir);
            } else {
                block();
            }
            return;
        }
        if(battery<=14f&&batteries>0){ swapBattery(); return; }
        toggleFlashlight();
    }

    public String toolName(String t){
        switch(t){
            case "bottle": return "Бутылка";
            case "belt": return "Ремень";
            case "rod": return "Штанга";
            case "glass": return "Осколок";
            default: return "";
        }
    }
    public String toolUseLabel(){
        switch(tool){
            case "bottle": return "БУТЫЛКА · отвлечь";
            case "belt": return bleeding?"РЕМЕНЬ · перевязать":"РЕМЕНЬ · стянуть дверь";
            case "rod": return "ШТАНГА · вооружиться";
            case "glass": return "ОСКОЛОК · удар/ловушка";
            default: return "ПОДРУЧНОЕ: ПУСТО";
        }
    }
    public void useTool(){
        if(state!=PLAY&&state!=PAUSE) return;
        if(tool==null||tool.isEmpty()){ setAnim("no",0.35f); sfx("no"); msg("Подручных предметов нет. Ищи в купе."); return; }
        boolean wasPause=(state==PAUSE);
        if(wasPause) setState(PLAY);
        switch(tool){
            case "bottle": {
                tool=""; sfx("glass"); vibrateMs=36; shakeT=0.14f;
                float lurePos=Math.max(MIN_PX,Math.min(MAX_PX,px+facing*240f));
                burst(lurePos,560,0xFFA8D8FF,14);
                floatText(lurePos,360,"ЗВОН!",0xFFA8D8FF);
                if(cur()!=null){
                    for(Enemy e:cur().enemies) if(!e.dead&&e.loc==comp){ e.lureT=4.5f; e.lureX=lurePos; e.setAnimState(E_SEARCH,4.5f); }
                }
                if(mWagon==wagon&&mLoc==comp&&mState>=M_ENTER&&mState!=M_LEAVE){
                    mX=Math.max(MIN_PX,Math.min(MAX_PX,mX+(mX>=px?95f:-95f)));
                    mState=M_LEAVE; mLeaving=true;
                    msg("Бутылка разбивается вдалеке — Он поворачивается на звон!");
                } else {
                    noise+=1.2f;
                    msg("Бутылка разбилась — враги отвлеклись на звук.");
                }
                break;
            }
            case "belt": {
                if(bleeding){
                    tool=""; bleeding=false; sfx("med");
                    floatText(px,265,"ПЕРЕВЯЗАНО",0xFF7CE08A);
                    msg("Ты стянул рану ремнём — кровь остановилась.");
                } else if(comp>=0){
                    tool=""; doorLocked=true; sfx("lock");
                    floatText(px,265,"ДВЕРЬ СТЯНУТА",0xFFE8B34B);
                    msg("Ремень стянул ручку двери. Он задержится дольше.");
                } else {
                    setAnim("no",0.35f); sfx("no");
                    msg("Ремень: остановит кровотечение или стянет дверь в купе.");
                    if(wasPause) setState(PAUSE);
                }
                break;
            }
            case "rod": {
                tool=""; weapon="Штанга"; weaponDmg=20; weaponDur=7; sfx("pickup");
                Wagon w=cur(); if(w!=null) w.doorStuck=false;
                floatText(px,265,"ШТАНГА В РУКАХ",0xFFE8B34B);
                msg("Снял латунную штангу занавески — крепкое оружие (+20 урон).");
                break;
            }
            case "glass": {
                Enemy near=nearestEnemy();
                if(near!=null&&Math.abs(near.x-px)<180f){
                    tool=""; near.hp-=22; near.staggerT=0.9f; near.setAnimState(E_STAGGER,0.9f); near.flashT=0.3f;
                    sfx("glass"); vibrateMs=48; hitStopT=0.06f; shakeT=0.20f;
                    burst(near.x,490,0xFFB03030,14); floatText(near.x,225,"-22",0xFFFFD94D);
                    if(near.hp<=0){ near.dead=true; near.deathT=0.85f; near.setAnimState(E_DEATH,0.85f); floatText(near.x,190,"УБИТ",0xFFFF6E64); }
                    msg("Осколок режет — враг отшатывается!");
                } else {
                    tool=""; noise+=0.3f; sfx("glass");
                    if(cur()!=null) for(Enemy e:cur().enemies) if(!e.dead&&e.loc==comp){ e.lureT=2.5f; e.lureX=px-facing*140f; }
                    floatText(px,265,"ОСКОЛКИ НА ПОЛУ",0xFFA8D8FF);
                    msg("Рассыпал осколки позади — враг сбивается с шага.");
                }
                break;
            }
        }
        saveDirty=true;
    }

    public void drinkTea(){
        Wagon w=cur();
        if(state!=PLAY||comp<0||w==null||w.teaDone[comp]||!isClassicComp()) return;
        w.teaDone[comp]=true;
        cold=0f; hunger=Math.max(0f,hunger-25f); sanity=clamp(sanity+10f);
        stamina=Math.min(100f,stamina+25f);
        quietMomentT=7.0f;
        setAnim("eat",0.7f); sfx("tea");
        floatText(px,265,"ТЕПЛО · +10 РАСС.",0xFFFFC95C);
        msg("Горячий чай из самовара. Холод уходит. На минуту стало тихо.");
        saveDirty=true;
    }

    public void explainDisabled(String id){
        sfx("no"); vibrateMs=Math.max(vibrateMs,14);
        if("action".equals(id)){ msg("Подойди к двери купе, тамбуру, щитку, окну или предмету."); return; }
        if("sec".equals(id)){
            if(hidden) msg("Воздух кончился — переведи дыхание, полоска сама наполнится.");
            else msg("Фонарь сел и запас пуст — ищи батарейки в купе.");
            return;
        }
        if("food".equals(id)){ msg("Еды нет. Ищи в купе."); return; }
        if("med".equals(id)){ msg("Лекарства нет. Ищи в купе."); return; }
        if("battery".equals(id)){ msg(batteries<=0?"Запасных батареек нет.":"Фонарь почти полный ("+(int)battery+"%)."); return; }
        if("tool".equals(id)){ msg("Подручных предметов нет (бутылка, ремень, штанга, осколок)."); return; }
        if("listen".equals(id)){ msg("Навык «Слушать» открывается в Журнале за обрывки билета."); return; }
        if("lock".equals(id)){ msg(comp<0?"Запереть можно только дверь купе.":"Нужен навык «Запирать» или ремень."); return; }
        if("barricade".equals(id)){ msg(comp<0?"Баррикада ставится в купе.":"Нужен навык и еда/оружие."); return; }
    }

    // Единый диспетчер кнопок для MainActivity, TestMain и SelfAudit.
    public boolean handleButton(String id){
        if(id==null) return false;
        if(state==PLAY&&doorAnimT>0&&("action".equals(id)||"sec".equals(id))){
            // Буфер касаний (#27): ни одно нажатие во время перехода двери не теряется!
            queuedBtnId=id; queuedBtnT=0.45f;
            return true;
        }
        switch(id){
            case "pause": togglePause(); return true;
            case "resume": if(state==PAUSE) togglePause(); return true;
            case "open_settings": prevState=state; setState(SETTINGS); sfx("ui_soft"); return true;
            case "open_backpack": prevState=state; setState(BACKPACK); sfx("ui_soft"); return true;
            case "npc_ask": dialogueAskHint(); return true;
            case "npc_trade": dialogueTrade(); return true;
            case "npc_leave": activeNpcComp=-1; setState(PLAY); sfx("ui_soft"); return true;
            case "start": case "retry": startRun(); return true;
            case "continue":
                if(hasActiveRun){
                    setState(PLAY);
                    if(cur()==null) genWagon(wagon);
                    snapCamera();
                    banner("Возвращение: вагон "+wagon+(smoking?" (курилка)":(comp>=0?" · купе "+(comp+1):"")));
                }
                return true;
            case "help": prevState=(state==SETTINGS?SETTINGS:state); setState(HELP); return true;
            case "back":
                if(state==HELP||state==JOURNAL||state==BACKPACK||state==SETTINGS){
                    setState(prevState==PAUSE?PAUSE:(prevState==SETTINGS?SETTINGS:(prevState==PLAY?PLAY:MENU)));
                    if(state==SETTINGS&&prevState==SETTINGS) setState(hasActiveRun?PAUSE:MENU);
                } else setState(MENU);
                return true;
            case "menu": setState(MENU); return true;
            case "go": setState(PLAY); enterWagon(wagon); sfx("door"); return true;
            case "close_note": closeNote(); return true;
            case "sec": pressSecondary(); return true;
            case "action": action(); return true;
            case "food": useFood(); return true;
            case "med": useMed(); return true;
            case "battery": swapBattery(); return true;
            case "tool": useTool(); return true;
            case "listen": listen(); return true;
            case "lock": lockDoor(); return true;
            case "barricade": barricade(); return true;
            case "audit": {
                SelfAudit.Report rep=SelfAudit.run(this);
                openNote("Самопроверка · VAGON 0", rep.toRussianText());
                return true;
            }
            case "journal":
                if(state==MENU||state==PAUSE||state==SETTINGS){
                    prevState=state==SETTINGS?MENU:state; setState(JOURNAL); sfx("scroll");
                } else {
                    String tip=sc().enemyHints[Math.min(sc().enemyHints.length-1,meta.truth[scenario]>=2?0:1)];
                    String ks=meta.chosenKeepsake>=0?KEEPSAKE_NAMES[meta.chosenKeepsake]+" ("+KEEPSAKE_BONUS[meta.chosenKeepsake]+")":"нет";
                    String learned=meta.learnedHints.isEmpty()?"Пока нет записей о гибели.":String.join("\n• ",meta.learnedHints);
                    openNote("Журнал · "+sc().title,
                        "Память: Вет. "+meta.truth[0]+"/5 · Жена "+meta.truth[1]+"/5 · Дочь "+meta.truth[2]+"/5\n"
                        +"Маш. "+meta.truth[3]+"/5 · Труп "+meta.truth[4]+"/5 | Обрывков: "+meta.tickets+"\n"
                        +"Вещь: "+ks+"\n\nСовет:\n"+tip+"\n\nУроки смертей:\n• "+learned);
                }
                return true;
            case "wagon0": wagonZero(); return true;
            case "ev0": chooseEvent(0); return true;
            case "ev1": chooseEvent(1); return true;
            case "ev2": chooseEvent(2); return true;
            case "mute": meta.muted=!meta.muted; saveDirty=true; return true;
            case "vibrate": meta.vibrate=!meta.vibrate; saveDirty=true; return true;
            case "keepsake": {
                boolean any=false; for(boolean k:meta.keepsake) if(k) any=true;
                if(!any){ meta.chosenKeepsake=-1; sfx("no"); return true; }
                for(int i=1;i<=6;i++){
                    int n=meta.chosenKeepsake+i; if(n>4) n=-1;
                    if(n==-1||meta.keepsake[n]){ meta.chosenKeepsake=n; break; }
                }
                saveDirty=true; return true;
            }
            default:
                if(id.startsWith("up")&&id.length()==3){
                    int idx=id.charAt(2)-'0';
                    if(idx>=0&&idx<4){
                        int cost=5+meta.upgrades[idx]*5;
                        if(meta.upgrades[idx]<3&&meta.tickets>=cost){ meta.tickets-=cost; meta.upgrades[idx]++; sfx("pickup"); saveDirty=true; }
                        else { sfx("no"); msg(meta.upgrades[idx]>=3?"Улучшение уже на максимуме.":"Не хватает обрывков: нужно "+cost+"."); }
                    }
                    return true;
                }
                if(id.startsWith("verb")&&id.length()==5){
                    int idx=id.charAt(4)-'0';
                    if(idx>=0&&idx<5){
                        if(!meta.verbs[idx]&&meta.tickets>=VERB_COST[idx]){ meta.tickets-=VERB_COST[idx]; meta.verbs[idx]=true; sfx("pickup"); saveDirty=true; }
                        else { sfx("no"); msg(meta.verbs[idx]?"Навык уже открыт.":"Не хватает обрывков: нужно "+VERB_COST[idx]+"."); }
                    }
                    return true;
                }
                return false;
        }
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
        if(state!=PLAY||hidden||hideDir!=0||doorAnimT>0||dir==0)return;
        if(dir!=facing){
            lastFacing=facing; facing=dir; turnT=0.22f; setAnim("turn",0.22f);
            burst(px,636,0xFFC8B89A,3);
        }
        float targetSp=350f*(stamina<15?0.62f:1f)*(limp?0.78f:1f);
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
        px=Math.max(minPx(),Math.min(maxPx(),nextPx));
        walkT+=dt*(targetSp/350f);
        moving=true; moveT=0.18f; idleTimer=0f; glanceT=0f;
        visualTilt+=(dir*1f-visualTilt)*Math.min(1f,dt*12f);
        Wagon w=cur();
        float silenceMul=(w!=null&&w.anomaly==0)?0.6f:1f;
        noise=Math.max(0,noise-dt*0.25f*silenceMul);
        if(w!=null&&w.anomaly==4) noise+=dt*0.45f;
        stepDustT-=dt;
        if(stepDustT<=0){ stepDustT=0.24f; particles.add(new Particle(px-dir*12,636,-dir*38,-22-rnd.nextFloat()*18,0x88CFC7B8,0.38f,3.2f)); }
        stepSfxT-=dt;
        if(stepSfxT<=0){ stepSfxT=limp?0.44f:0.34f; sfx("step"); }
    }

    // Единый резолвер главной контекстной кнопки (#30, #31, #33, #39).
    public Target resolveTarget(){
        Target t=new Target();
        if(state!=PLAY) return t;
        if(hideDir>0){ t.kind=Target.T_HIDE_TOGGLE; t.label="ОТМЕНА"; t.style=1; return t; }
        if(hideDir<0){ t.kind=Target.T_HIDE_TOGGLE; t.label="ВЫЛЕЗАЕШЬ"; t.style=1; return t; }
        if(hidden){ t.kind=Target.T_HIDE_TOGGLE; t.label="ВЫЛЕЗТИ"; t.style=1; return t; }
        if(smoking){
            if(px>=700f){ t.kind=Target.T_SMOKE_RIGHT; t.x=840f; t.label="ВАГОН "+smokeRightWagon+" >"; t.style=1; return t; }
            if(px<=300f){ t.kind=Target.T_SMOKE_LEFT; t.x=160f; t.label="< ВАГОН "+smokeLeftWagon; t.style=1; return t; }
            t.kind=Target.T_SMOKE_REST; t.x=500f; t.label=smokeRested?"ПЕРЕДОХНУТЬ":"ОТДОХНУТЬ"; t.style=1; return t;
        }
        // БОЙ ВСЕГДА ИМЕЕТ ПРИОРИТЕТ над дверьми, окнами и объектами (#33, #44)!
        if(combatActive()){
            Enemy near=nearestEnemy();
            t.kind=Target.T_COMBAT; t.x=near!=null?near.x:px; t.style=2;
            if(gun&&ammo>0&&nearestEnemyDist()>185f){ t.label="ОГОНЬ · "+ammo; t.disabled=false; }
            else { t.label=weapon.isEmpty()?"БИТЬ":"БИТЬ · "+weapon; t.disabled=stamina<7; }
            return t;
        }
        Wagon w=cur();
        if(w==null) return t;
        if(comp>=0){
            // Ближайший лут в щедром радиусе 175px
            Loot bestL=null; float bestLd=175f;
            for(Loot l:w.loot) if(!l.taken&&l.comp==comp&&Math.abs(l.x-px)<bestLd){ bestLd=Math.abs(l.x-px); bestL=l; }
            if(bestL!=null){ t.kind=Target.T_LOOT; t.x=bestL.x; t.label="ВЗЯТЬ: "+lootName(bestL.kind).toUpperCase(); t.style=1; return t; }
            // Выход в коридор (всегда доступен справа)
            if(px>EXIT_X-190f){ t.kind=Target.T_EXIT_COMP; t.x=EXIT_X-30f; t.label="ВЫЙТИ >"; t.style=3; return t; }
            // Спящая тварь на верхней полке (#40)
            for(int ei=0;ei<w.enemies.size();ei++){
                Enemy e=w.enemies.get(ei);
                if(!e.dead&&e.loc==comp&&e.sleeping&&px<390f){
                    t.kind=Target.T_BUNK_LURKER; t.idx=ei; t.x=280f; t.label="ПРОВЕР. ПОЛКУ"; t.style=2; return t;
                }
            }
            // Прятки под нижней полкой слева
            if(px<330f){ t.kind=Target.T_HIDE; t.x=245f; t.label="СПРЯТАТЬСЯ"; t.style=1; return t; }
            // Живой сюжетный NPC (#42)
            if(w.npcIdx[comp]>=0&&Math.abs(px-640f)<185f){
                t.kind=Target.T_NPC; t.idx=comp; t.x=560f; t.label="ПОГОВОРИТЬ"; t.style=3; return t;
            }
            // Горячий чай у самовара
            if(isClassicComp()&&!w.teaDone[comp]&&Math.abs(px-455f)<165f){
                t.kind=Target.T_TEA; t.x=455f; t.label="ВЫПИТЬ ЧАЙ"; t.style=3; return t;
            }
            // Особое действие купе
            if(!compActionLabel().isEmpty()&&Math.abs(px-520f)<175f){
                t.kind=Target.T_COMP_ACT; t.x=520f; t.label=compActionLabel(); t.style=1; return t;
            }
            // Осмотр окна (#30, #36) — работает ВСЕГДА и никогда не бывает пустым кликом!
            if(Math.abs(px-560f)<220f&&!w.windowChecked[comp]){
                t.kind=Target.T_WINDOW; t.x=560f; t.label="ОКНО"; t.style=1; return t;
            }
            // Записка (или повторный осмотр окна)
            t.kind=w.windowChecked[comp]?Target.T_NOTE:Target.T_WINDOW;
            t.x=560f; t.label=w.windowChecked[comp]?"ЗАПИСКА":"ОКНО"; t.style=1; return t;
        }
        // Коридор (0..2400)
        if(bleeding&&"belt".equals(tool)){ t.kind=Target.T_TOOL_BELT; t.label="ПЕРЕВЯЗАТЬ"; t.style=1; return t; }
        if(mWagon==wagon&&mLoc==comp&&mState>=M_ENTER&&"bottle".equals(tool)){ t.kind=Target.T_TOOL_BOTTLE; t.label="БРОСИТЬ"; t.style=1; return t; }
        if(px>=RIGHT_EXIT_X-185f){
            t.kind=Target.T_RIGHT_EXIT; t.x=RIGHT_EXIT_X-25f;
            t.label=wagon==1?"ЛОКОМОТИВ >":(w.locked&&!w.unlocked?"ОТКРЫТЬ":"ВАГОН "+(wagon-1)+" >");
            t.style=w.locked&&!w.unlocked?2:1; return t;
        }
        if(px<=LEFT_EXIT_X+185f){
            t.kind=Target.T_LEFT_EXIT; t.x=LEFT_EXIT_X+25f;
            t.label=wagon<WAGONS?"< ВАГОН "+(wagon+1):"ТУПИК";
            t.style=1; t.disabled=wagon>=WAGONS; return t;
        }
        // Лут в коридоре
        Loot bestCl=null; float bestCd=155f;
        for(Loot l:w.loot) if(!l.taken&&l.comp==-1&&Math.abs(l.x-px)<bestCd){ bestCd=Math.abs(l.x-px); bestCl=l; }
        if(bestCl!=null){ t.kind=Target.T_LOOT; t.x=bestCl.x; t.label="ВЗЯТЬ: "+lootName(bestCl.kind).toUpperCase(); t.style=1; return t; }
        // Электрощиток
        if(w.fuseBroken&&!w.fuseFixed&&Math.abs(px-FUSE_X)<118f){
            t.kind=Target.T_FUSE; t.x=FUSE_X; t.label="ЩИТОК"; t.style=1; return t;
        }
        // Служебный переход
        if(w.shortcut&&wagon>1&&Math.abs(px-SHORTCUT_X)<108f){
            t.kind=Target.T_SHORTCUT; t.x=SHORTCUT_X; t.label="ПЕРЕХОД"; t.style=3; return t;
        }
        // Ближайшая из 8 дверей купе (щедрый радиус 155px + авто-подход!)
        int bestDoor=-1; float bestDd=155f;
        for(int i=0;i<COMPS;i++){
            float dd=Math.abs(DOOR_X[i]-px);
            if(dd<bestDd){ bestDd=dd; bestDoor=i; }
        }
        if(bestDoor>=0){
            t.kind=Target.T_DOOR; t.idx=bestDoor; t.x=DOOR_X[bestDoor];
            if(w.compLocked[bestDoor]&&!w.knocked[bestDoor]){ t.label="ПОСТУЧАТЬ · К"+(bestDoor+1); t.style=1; }
            else if(w.compLocked[bestDoor]){ t.label="ОТКРЫТЬ · К"+(bestDoor+1); t.style=2; }
            else { t.label="ВОЙТИ · К"+(bestDoor+1); t.style=1; }
            return t;
        }
        return t;
    }

    public int mainActionStyle(){ return resolveTarget().style; }
    public String mainActionLabel(){ return resolveTarget().label; }
    public boolean mainActionAvailable(){
        Target t=resolveTarget();
        return t.kind!=Target.T_NONE && !t.disabled;
    }

    public String actionHint(){
        return mainActionLabel();
    }

    public String lootName(String k){
        switch(k){case "battery":return "батарейки";case "food":return "еда";case "med":return "лекарство";
            case "key":return "ключ";case "weapon":return "оружие";case "gun":return "пистолет";
            case "ammo":return "патроны";case "memory":return "фрагмент";
            case "bottle":return "бутылка";case "belt":return "ремень";
            case "rod":return "штанга";case "glass":return "осколок";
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
            comp=target; lastComp=target; px=800; displayPx=800; facing=-1; vx=0; camX=0f;
            hideBlend=0f; hideDir=0; holdingBreath=false; breathExhaustT=0f; wagonVisitedAnyComp=true;
            transitionT=0.38f; transitionLabel="КУПЕ "+(target+1)+" · ВАГОН "+wagon;
            if(cur().oldChalk[target]){
                banner("Купе "+(target+1)+". На двери — твоя прошлая метка мелом.");
                msg("Ты уже отмечал это купе в другом забеге.");
            } else if(cur().justLeft[target]){
                banner("Купе "+(target+1)+". Полка ещё тёплая.");
                msg("Кто-то вышел из этого купе за мгновение до тебя.");
            } else {
                banner("Купе "+(target+1)+". Дверь выхода — справа.");
            }
            if(meta.verbs[3]){ cur().chalk[target]=true; meta.rememberChalk(wagon,target); }
            for(Enemy e:cur().enemies) if(!e.dead&&e.loc==target&&!e.sleeping&&!e.disguised){ e.setAnimState(E_APPEAR,0.65f); }
            // #22 Редкий спокойный момент в пустом купе.
            if(!enemyHere()&&isClassicComp()&&!cur().teaDone[target]&&quietMomentT<=0f){
                quietMomentT=5.5f; sfx("hum");
            }
            if(!cur().compEventDone[target]){
                cur().compEventDone[target]=true;
                if(cur().npcIdx[target]<0&&rnd.nextFloat()<0.30f) triggerEvent();
            }
            saveDirty=true;
        } else if(kind==1){
            comp=-1; px=DOOR_X[Math.max(0,Math.min(COMPS-1,lastComp))]; displayPx=px; facing=1; vx=0;
            doorLocked=false; barricaded=false; mLeaving=false; holdingBreath=false; breathExhaustT=0f;
            snapCamera();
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
            enterWagon(n); px=135f; displayPx=135f; facing=1; vx=0; snapCamera();
            banner("Вагон "+n+" — "+Content.CARRIAGE_THEMES[cur().theme]+".");
        } else if(kind==5){
            int n=smokeLeftWagon>0?smokeLeftWagon:wagon;
            enterWagon(n); px=RIGHT_EXIT_X-110f; displayPx=px; facing=-1; vx=0; snapCamera();
            banner("Обратно в вагон "+n+".");
        }
    }

    public void inspectWindow(){
        Wagon w=cur(); if(state!=PLAY||comp<0||w==null) return;
        w.windowChecked[comp]=true;
        setAnim("note",0.5f); sfx("scroll");
        String body=Content.WINDOW_INSPECT[Math.max(0,Math.min(3,weather))];
        if(w.anomaly==2){
            body+="\n\n"+Content.WINDOW_ANOMALY_INSPECT;
            sanity=clamp(sanity-4f);
            floatText(px,280,"ОТРАЖЕНИЕ! -4 РАСС",0xFF9B7BD4);
        } else if(weather==Game.W_STATION){
            sanity=clamp(sanity+5f);
            floatText(px,280,"СТАНЦИЯ · +5 РАСС",0xFFFFC95C);
        } else {
            quietMomentT=Math.max(quietMomentT,3.5f);
            floatText(px,280,"ОСМОТРЕЛ ОКНО",0xFFA8D8FF);
        }
        if(mState==Game.M_WARNING||mWagon==wagon){
            body+="\n\nНа тёмном стекле отражается холодный синий отблеск чужого фонаря.";
        }
        openNote("Окно · Купе "+(comp+1), body);
        saveDirty=true;
    }

    public void knockDoor(int idx){
        Wagon w=cur(); if(w==null||idx<0||idx>=COMPS) return;
        w.knocked[idx]=true; sfx("knock"); noise+=0.45f;
        boolean enemyInside=false;
        for(Enemy e:w.enemies) if(!e.dead&&e.loc==idx) enemyInside=true;
        if(w.npcIdx[idx]>=0&&!enemyInside){
            w.compLocked[idx]=false;
            floatText(DOOR_X[idx],340,"ОТКРЫЛИ!",0xFF7FE692);
            msg("Изнутри щёлкает шпингалет: «Проходи, только закрой за собой».");
        } else if(enemyInside){
            floatText(DOOR_X[idx],340,"СКРЕЖЕТ!",0xFFFF6B5E);
            msg("В ответ по двери медленно скребут изнутри… Лучше не открывать.");
        } else if(!w.fuseBroken||w.fuseFixed){
            w.compLocked[idx]=false;
            floatText(DOOR_X[idx],340,"ПОДДАЛАСЬ!",0xFFFFC95C);
            msg("Замок щёлкает от стука — пусто, можно войти.");
        } else {
            floatText(DOOR_X[idx],340,"НУЖЕН ЩИТОК",0xFFFFC95C);
            msg("Электрозамок молчит. Почини щиток в центре коридора!");
        }
        saveDirty=true;
    }

    public void repairFuse(){
        Wagon w=cur(); if(w==null||!w.fuseBroken||w.fuseFixed) return;
        w.fuseFixed=true; w.fuseBroken=false; sfx("fuse"); vibrateMs=42;
        for(int i=0;i<COMPS;i++) if(w.compLocked[i]&&w.knocked[i]) w.compLocked[i]=false;
        // Щиток снимает блокировку с одной случайной запертой двери сразу.
        for(int i=0;i<COMPS;i++) if(w.compLocked[i]){ w.compLocked[i]=false; break; }
        burst(FUSE_X,420,0xFFFFD87A,14);
        floatText(FUSE_X,330,"СВЕТ ВОССТАНОВЛЕН",0xFF7FE692);
        msg("Реле щёлкает: лампы разгораются ровнее, электрозамки отпустило.");
        sanity=clamp(sanity+5f);
        saveDirty=true;
    }

    public void checkBunkLurker(int eIdx){
        Wagon w=cur(); if(w==null||eIdx<0||eIdx>=w.enemies.size()) return;
        Enemy e=w.enemies.get(eIdx);
        if(e.dead||!e.sleeping) return;
        e.sleeping=false; e.x=265f; e.facing=px>=e.x?1:-1;
        e.hp-=14f; e.staggerT=0.75f; e.setAnimState(E_STAGGER,0.75f); e.flashT=0.35f;
        sfx("hit"); shakeT=0.20f; vibrateMs=55;
        burst(e.x,440,0xFFFFC95C,14);
        floatText(e.x,230,"ЗАСТАЛ! -14",0xFFFFC95C);
        msg("Тварь падает с верхней полки! Ты успел ударить первым!");
        if(e.hp<=0){ e.dead=true; e.deathT=0.85f; e.setAnimState(E_DEATH,0.85f); floatText(e.x,190,"УБИТ",0xFFFF6E64); }
    }

    public void openDialogue(int cIdx){
        Wagon w=cur(); if(w==null||cIdx<0||cIdx>=COMPS||w.npcIdx[cIdx]<0) return;
        activeNpcComp=cIdx; dialogueAskedHint=false; w.npcTalked[cIdx]=true;
        Content.NpcDef npc=Content.SCENARIO_NPCS[scenario][w.npcIdx[cIdx]];
        dialogueText=passGrudge>=2?npc.grudgeLine:npc.greeting;
        setState(DIALOGUE); sfx("scroll");
    }
    public void dialogueAskHint(){
        Wagon w=cur(); if(w==null||activeNpcComp<0||w.npcIdx[activeNpcComp]<0) return;
        Content.NpcDef npc=Content.SCENARIO_NPCS[scenario][w.npcIdx[activeNpcComp]];
        dialogueAskedHint=true; sfx("ui_soft");
        String extra="";
        for(Enemy e:w.enemies){
            if(!e.dead&&e.loc>=0&&e.sleeping){ extra="\n\n«Тише: в купе "+(e.loc+1)+" кто-то хрипит на верхней полке.»"; break; }
            if(!e.dead&&e.loc>=0&&e.disguised){ extra="\n\n«В купе "+(e.loc+1)+" сидит не человек. Он не дышит.»"; break; }
        }
        dialogueText=(passGrudge>=2?npc.grudgeLine:npc.hintLine)+extra;
        if(passGrudge<2) sanity=clamp(sanity+3f);
    }
    public void dialogueTrade(){
        Wagon w=cur(); if(w==null||activeNpcComp<0||w.npcIdx[activeNpcComp]<0) return;
        if(w.npcTraded[activeNpcComp]){ dialogueText="Мы уже обменялись. Береги себя."; sfx("no"); return; }
        Content.NpcDef npc=Content.SCENARIO_NPCS[scenario][w.npcIdx[activeNpcComp]];
        boolean has="food".equals(npc.tradeGiveKind)?(food>0):(batteries>0);
        if(!has){
            dialogueText="У тебя нет "+("food".equals(npc.tradeGiveKind)?"еды":"запасной батарейки")+". Приходи позже.";
            sfx("no"); return;
        }
        if("food".equals(npc.tradeGiveKind)) food--; else batteries--;
        w.npcTraded[activeNpcComp]=true; passTrust++; helpedCount++;
        switch(npc.tradeRewardKind){
            case "med": med++; break;
            case "key": keys++; break;
            case "ammo": ammo+=2; break;
            case "ticket": ticketsEarned+=3; break;
            case "memory": gainMemory(); break;
            default: batteries++; break;
        }
        sfx("pickup"); vibrateMs=30;
        dialogueText="«Спасибо, что не прошёл мимо. Возьми это — пригодится впереди.»\n(Получено: "+lootName(npc.tradeRewardKind)+")";
        saveDirty=true;
    }

    public void action(){
        if(state!=PLAY) return;
        if(doorAnimT>0){ queuedBtnId="action"; queuedBtnT=0.45f; return; }
        Target t=resolveTarget();
        if(t.kind==Target.T_HIDE_TOGGLE){ hide(); return; }
        if(t.kind==Target.T_SMOKE_RIGHT){
            if(px<780f){ goToTarget(830f, Target.T_SMOKE_RIGHT, -1); return; }
            startDoorScene(4,0); return;
        }
        if(t.kind==Target.T_SMOKE_LEFT){
            if(px>220f){ goToTarget(170f, Target.T_SMOKE_LEFT, -1); return; }
            startDoorScene(5,0); return;
        }
        if(t.kind==Target.T_SMOKE_REST){
            setAnim("smoke",0.9f); sfx("smoke");
            stamina=100; cold=0f; limp=false; quietMomentT=Math.max(quietMomentT,8.0f);
            if(!smokeRested){
                smokeRested=true; sanity=clamp(sanity+6); hunger=Math.max(0f,hunger-12f);
                if(hp<55f){ hp=clamp(hp+4); floatText(px,300,"Передохнул (+4 ЗД, тепло)",0xFF9FD8C9); }
                else floatText(px,300,"Согрелся (+6 РАСС)",0xFF9FD8C9);
            } else floatText(px,300,"Силы и тепло восстановлены",0xFF9FD8C9);
            msg("Сидишь, куришь, слушаешь колёса. Здесь тепло и тебя не тронут.");
            saveDirty=true; return;
        }
        if(t.kind==Target.T_COMBAT){
            Enemy near=nearestEnemy();
            float reach=weaponReach();
            if(gun&&ammo>0&&nearestEnemyDist()>185f){ facing=near.x>=px?1:-1; shoot(); }
            else if(near!=null&&Math.abs(near.x-px)<=reach){ facing=near.x>=px?1:-1; attack(); }
            else if(near!=null){ tapEnemy(near); }
            else { attack(); }
            return;
        }
        if(t.kind==Target.T_LOOT){
            Wagon w=cur();
            for(Loot l:w.loot) if(!l.taken&&l.comp==comp&&Math.abs(l.x-t.x)<10f){
                if(Math.abs(l.x-px)>75f&&!instantTransitions){ goToTarget(l.x, Target.T_LOOT, -1); return; }
                takeLoot(l); return;
            }
        }
        if(t.kind==Target.T_EXIT_COMP){
            if(px<EXIT_X-95f&&!instantTransitions){ goToTarget(EXIT_X-30f, Target.T_EXIT_COMP, -1); return; }
            startDoorScene(1,0); return;
        }
        if(t.kind==Target.T_HIDE){
            if(px>290f&&!instantTransitions){ goToTarget(245f, Target.T_HIDE, -1); return; }
            hide(); return;
        }
        if(t.kind==Target.T_BUNK_LURKER){ checkBunkLurker(t.idx); return; }
        if(t.kind==Target.T_NPC){ openDialogue(t.idx); return; }
        if(t.kind==Target.T_TEA){
            if(Math.abs(px-455f)>75f&&!instantTransitions){ goToTarget(455f, Target.T_TEA, -1); return; }
            drinkTea(); return;
        }
        if(t.kind==Target.T_COMP_ACT){ doCompAction(); return; }
        if(t.kind==Target.T_WINDOW){ inspectWindow(); return; }
        if(t.kind==Target.T_NOTE){ readNote(); return; }
        if(t.kind==Target.T_TOOL_BELT||t.kind==Target.T_TOOL_BOTTLE){ useTool(); return; }
        if(t.kind==Target.T_RIGHT_EXIT){
            if(px<RIGHT_EXIT_X-95f&&!instantTransitions){ goToTarget(RIGHT_EXIT_X-25f, Target.T_RIGHT_EXIT, -1); return; }
            if(wagon==1){ locomotive(); return; }
            Wagon w=cur(); ensureLockedKey(w);
            if(w.doorStuck){
                w.doorStuck=false; lockedRattleT=0.42f; lockedRattleIdx=COMPS;
                setAnim("no",0.40f); sfx("door_locked"); vibrateMs=32;
                floatText(px,280,"РУЧКА ЗАЕЛА!",0xFFFFC95C);
                msg("Ручка заела — поезд не любит спешку. Дёрни ещё раз!"); return;
            }
            if(w.locked&&!w.unlocked){
                if(keys>0){ keys--; w.unlocked=true; sfx("lock"); floatText(px,280,"ОТКРЫТО!",0xFFE8B34B); msg("Ключ поворачивается. Дальше — хуже."); }
                else {
                    lockedRattleT=0.45f; lockedRattleIdx=COMPS;
                    setAnim("no",0.45f); sfx("door_locked"); vibrateMs=35;
                    floatText(px,280,"ЗАКРЫТО · НУЖЕН КЛЮЧ",0xFFFF6E64);
                    msg("Ручка не поддаётся. Ключ в одном из открытых купе этого вагона."); return;
                }
            }
            startDoorScene(2,0); return;
        }
        if(t.kind==Target.T_LEFT_EXIT){
            if(wagon>=WAGONS){ setAnim("no",0.4f); sfx("no"); msg("Тупик — дальше вагонов нет. Вперёд только направо."); return; }
            if(px>LEFT_EXIT_X+95f&&!instantTransitions){ goToTarget(LEFT_EXIT_X+25f, Target.T_LEFT_EXIT, -1); return; }
            startDoorScene(3,0); return;
        }
        if(t.kind==Target.T_FUSE){
            if(Math.abs(px-FUSE_X)>75f&&!instantTransitions){ goToTarget(FUSE_X, Target.T_FUSE, -1); return; }
            repairFuse(); return;
        }
        if(t.kind==Target.T_SHORTCUT){
            msg("Служебный переход. Поезд помнит тебя."); sfx("door");
            wagonsPassed++; enterWagon(wagon-1); px=135f; displayPx=135f; facing=1; snapCamera(); return;
        }
        if(t.kind==Target.T_DOOR){
            int di=t.idx;
            if(Math.abs(px-DOOR_X[di])>72f&&!instantTransitions){ goToTarget(DOOR_X[di], Target.T_DOOR, di); return; }
            Wagon w=cur();
            if(w.compLocked[di]){
                if(!w.knocked[di]){ knockDoor(di); return; }
                if(keys>0){ keys--; w.compLocked[di]=false; sfx("lock"); floatText(DOOR_X[di],320,"ОТКРЫТО КЛЮЧОМ",0xFF7FE692); }
                else {
                    lockedRattleT=0.42f; lockedRattleIdx=di; sfx("door_locked"); vibrateMs=28;
                    floatText(DOOR_X[di],320,"ЗАПЕРТО",0xFFFF6B5E);
                    msg(w.fuseBroken?"Электрозамок заблокирован. Почини щиток в центре коридора!":"Дверь заперта изнутри.");
                    return;
                }
            }
            startDoorScene(0,di); return;
        }
        explainDisabled("action");
        setAnim("no",0.35f);
    }

    private void goToTarget(float tx, int kind, int idx){
        destX=Math.max(minPx(),Math.min(maxPx(),tx));
        destAction=true; pendingAttack=false;
        pendingTargetKind=kind; pendingTargetIdx=idx;
    }

    public void enterComp(int idx){
        if(state!=PLAY||hidden||smoking||comp>=0||idx<0||idx>=COMPS)return;
        if(Math.abs(DOOR_X[idx]-px)<72f) action();
        else goTo(DOOR_X[idx],true);
    }

    void takeLoot(Loot l){
        l.taken=true; vibrateMs=30; setAnim("pickup",0.52f); sfx("pickup");
        pickupBlend=0.48f; pickupKind=l.kind; pickupSrcX=l.x;
        floatText(l.x,415,"+ "+lootName(l.kind),0xFF9FD8C9);
        burst(l.x,515,0xFFE8B34B,10);
        // Иконка предмета летит к кнопке ПАУЗА/РЮКЗАК или к панели сверху.
        float tx=520f, ty=40f;
        float sx0=(comp<0&&!smoking)?(l.x-camX):(l.x/1000f*1280f);
        if("food".equals(l.kind)||"med".equals(l.kind)||"battery".equals(l.kind)||"bottle".equals(l.kind)||"belt".equals(l.kind)||"rod".equals(l.kind)||"glass".equals(l.kind)){
            tx=1170f; ty=42f;
        } else if("gun".equals(l.kind)||"ammo".equals(l.kind)){
            tx=1095f; ty=636f;
        }
        flyingIcons.add(new FlyingIcon(sx0,500f,tx,ty,l.kind));
        switch(l.kind){
            case "battery":
                if(battery<40){ battery=clamp(battery+45); msg("Вставил свежие батарейки (+45%)."); }
                else { batteries++; msg("Батарейки в запас (+1). Замена — в «ПАУЗА» или при разрядке."); }
                break;
            case "food": food++; msg("Еда. В рюкзаке (ПАУЗА)."); break;
            case "med": med++; msg("Лекарство. Останавливает кровь и хромоту (ПАУЗА)."); break;
            case "key": keys++; msg("Ключ от перехода. Тяжёлый, как вина."); break;
            case "weapon": {
                String[] ws={"Труба","Топор","Нож","Гаечный ключ"};
                weapon=ws[rnd.nextInt(ws.length)]; weaponDmg=16+rnd.nextInt(14); weaponDur=5+rnd.nextInt(6);
                msg(weapon+". Хватит ненадолго."); break;
            }
            case "bottle": case "belt": case "rod": case "glass":
                tool=l.kind;
                msg("Подручное: "+toolName(l.kind)+". Используй через «ПАУЗА».");
                break;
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
        if(state!=PLAY&&state!=PAUSE) return;
        if(batteries<=0){
            setAnim("no",0.4f); explainDisabled("battery");
            floatText(px,280,"НЕТ БАТАРЕЕК",0xFFFF6E64);
            return;
        }
        if(battery>=95f){
            setAnim("no",0.35f); explainDisabled("battery");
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
        float reach=weaponReach();
        if(Math.abs(e.x-px)<=reach){ destX=-1; pendingAttack=false; attack(); }
        else {
            pendingAttack=true; destAction=false;
            destX=Math.max(minPx(),Math.min(maxPx(),e.x-(e.x>px?reach*0.72f:-reach*0.72f)));
            msg("Подбегаешь к врагу…");
        }
    }

    public void attack(){
        if(state!=PLAY||hidden)return;
        if(doorAnimT>0){ queuedBtnId="action"; queuedBtnT=0.45f; return; }
        boolean isHeavy="Топор".equals(weapon)||"Гаечный ключ".equals(weapon);
        boolean isFast="Нож".equals(weapon)||"Осколок".equals(weapon);
        float stamCost=isHeavy?11f:(isFast?7f:("Труба".equals(weapon)||"Штанга".equals(weapon)?9f:7f));
        if(stamina<stamCost){ setAnim("no",0.4f); sfx("no"); floatText(px,280,"НЕТ СИЛ",0xFFFF6E64); msg("Выдыхаешься. Пережди секунду."); return; }
        stamina-=stamCost;
        noise+=(cur()!=null&&cur().anomaly==0)?0.6f:1f;
        attackDur=isHeavy?0.50f:(isFast?0.32f:("Труба".equals(weapon)||"Штанга".equals(weapon)?0.42f:0.36f));
        attackT=attackDur;
        float reach=weaponReach();
        Enemy best=null; float bd=reach+24f;
        for(Enemy e:cur().enemies) if(!e.dead&&e.loc==comp&&!e.sleeping&&!e.onRack&&Math.abs(e.x-px)<bd){ bd=Math.abs(e.x-px); best=e; }
        if(best==null){
            sfx("miss");
            floatText(px,300,"ПРОМАХ",0xFFCFC7B8);
            msg(weapon.isEmpty()?"Ты машешь кулаком в пустоту.":"Взмах мимо.");
            return;
        }
        best.disguised=false;
        facing=best.x>=px?1:-1;
        heroSpamCount++;
        // Двойник (#44): 3 удара подряд без паузы/уклонения -> парирует и переходит в замах!
        if(scenario==4&&heroSpamCount>=3&&best.animState!=E_WINDUP&&best.staggerT<=0f){
            heroSpamCount=0;
            best.setAnimState(E_WINDUP,0.62f); best.windup=0.14f;
            sfx("door_locked"); floatText(best.x,225,"ПАРИРОВАЛ!",0xFFFFC95C);
            msg("Двойник запомнил ритм и отбил удар! Уклоняйся или бей в замах.");
            return;
        }
        float dmg=weapon.isEmpty()?10:weaponDmg;
        if(meta.chosenKeepsake==0) dmg+=3;
        if(hurtHand) dmg*=0.75f;
        boolean counter=(best.animState==E_WINDUP&&best.windup>=0.10f);
        if(counter){
            dmg*=(isFast?1.90f:1.65f);
            stamina=Math.min(100f,stamina+10f);
            best.guardT=0f;
            sfx("counter");
            floatText(best.x,182,"КОНТР.!",0xFFFFD87A);
        } else if(scenario==0&&best.guardT>0f&&!isHeavy){
            dmg*=0.48f;
            sfx("block");
            floatText(best.x,190,"БЛОК!",0xFFA8D8FF);
            msg("Солдат держит стойку! Бей в его замах или тяжёлым оружием.");
        } else {
            sfx("hit");
        }
        best.hp-=dmg; best.flashT=0.32f; best.staggerT=counter?0.95f:(isHeavy?0.78f:0.42f); best.windup=0;
        best.setAnimState(E_STAGGER,best.staggerT);
        best.vx+=facing*(counter?380f:("Труба".equals(weapon)||"Штанга".equals(weapon)?340f:285f));
        if(scenario==0&&!counter&&!isHeavy&&rnd.nextFloat()<0.45f) best.guardT=1.8f;
        else if(isHeavy) best.guardT=0f;
        vibrateMs=counter?72:52; hitStopT=counter?0.10f:0.06f; shakeT=counter?0.28f:0.20f;
        burst(best.x,490,counter?0xFFFFD87A:0xFFB03030,counter?22:16);
        burst(best.x,545,0xFFCFC7B8,8);
        floatText(best.x,225,"-"+(int)Math.ceil(dmg),counter?0xFFFFD87A:0xFFFFD94D);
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
        } else if(counter){
            msg("Точный контрудар прямо в замах!");
        } else {
            msg("Попадание! Оно отлетает назад.");
        }
    }

    public void shoot(){
        if(state!=PLAY||hidden)return;
        if(doorAnimT>0){ queuedBtnId="action"; queuedBtnT=0.45f; return; }
        if(!gun){ setAnim("no",0.4f); sfx("no"); msg("Пистолета нет. Он редко попадается в купе."); return; }
        if(ammo<=0){ setAnim("no",0.4f); sfx("no"); floatText(px,280,"НЕТ ПАТРОНОВ",0xFFFF6E64); msg("Щелчок. Барабан пуст."); return; }
        ammo--; noise+=(cur()!=null&&cur().anomaly==0)?1.8f:3f;
        muzzleT=0.16f; muzzleX=px+facing*55; muzzleHitX=Math.min(maxPx(),Math.max(minPx(),px+facing*650));
        screenFlashT=0.08f; screenFlashColor=0x55FFE08A; shakeT=0.28f; vibrateMs=90; sfx("gun");
        Enemy best=null; float bd=700;
        for(Enemy e:cur().enemies) if(!e.dead&&e.loc==comp&&!e.sleeping&&!e.onRack&&(e.x-px)*facing>0&&Math.abs(e.x-px)<bd){bd=Math.abs(e.x-px);best=e;}
        if(best!=null){
            muzzleHitX=best.x; best.disguised=false;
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
            pendingAttack=false; destX=Math.max(minPx(),Math.min(maxPx(),x)); destAction=act;
            pendingTargetKind=Target.T_NONE; pendingTargetIdx=-1;
        }
    }
    public void dodge(int dir){
        if(state!=PLAY||hidden||doorAnimT>0)return;
        if(dodgeCd>0f){ setAnim("no",0.25f); sfx("no"); msg("Ещё переводишь дыхание после уклонения."); return; }
        if(stamina<16){ setAnim("no",0.4f); sfx("no"); floatText(px,280,"НЕТ СИЛ",0xFFFF6E64); msg("Не хватает выносливости для уклонения."); return; }
        boolean perf=anyWindupHere();
        dir=dir<0?-1:1;
        dodgeDir=dir; dodgeGhostX=px;
        stamina-=16; if(perf) stamina=Math.min(100f,stamina+14f);
        heroSpamCount=0;
        dodgeT=0.48f; dodgeCd=0.65f; destX=-1; pendingAttack=false; setAnim("dodge",0.48f); sfx("dodge");
        px=Math.max(minPx(),Math.min(maxPx(),px+dir*115)); facing=dir; noise+=0.35f;
        burst(dodgeGhostX,625,perf?0xFF7FE692:0x99CFC7B8,7);
        if(perf){ floatText(px,265,"ИДЕАЛЬНО!",0xFF7FE692); msg("Идеальный уклон! Силы возвращаются."); }
        else msg("Уклонение!");
    }
    public void block(){
        if(state!=PLAY||hidden||doorAnimT>0)return;
        if(stamina<8){ setAnim("no",0.35f); sfx("no"); floatText(px,280,"НЕТ СИЛ",0xFFFF6E64); msg("Не хватает выносливости для блока."); return; }
        stamina-=8; heroSpamCount=0;
        blockT=0.72f; setAnim("block",0.72f); sfx("block");
        msg("Блок. Держись.");
    }
    // Конечная задержка дыхания (#34): переключение, шкала 0..100%, срыв в шумный вдох на нуле!
    public void holdBreath(){
        if(state!=PLAY||!hidden) return;
        if(breathExhaustT>0f){
            sfx("no"); floatText(px,465,"ЗАДЫХАЕШЬСЯ!",0xFFFF6B5E);
            msg("Воздух кончился — дай лёгким набрать дыхание!");
            return;
        }
        holdingBreath=!holdingBreath;
        breathT=holdingBreath?Math.max(0.1f,breathReserve/18f):0f;
        if(holdingBreath){
            sfx("ui_soft");
            floatText(px,470,"НЕ ДЫШУ",0xFF9FE4D6);
            msg("Ты затаил дыхание. Следи за полоской воздуха!");
        } else {
            floatText(px,470,"ВЫДОХ",0xFFD8D0C0);
            msg("Тихо выдыхаешь — лёгкие снова набирают воздух.");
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
                int beforeSt=state;
                triggerEvent();
                if(state==beforeSt){
                    ticketsEarned+=2; sanity=clamp(sanity+6f);
                    floatText(px,300,"+2 БИЛЕТА · РАЗГАДАНО",0xFFFFC95C);
                    msg("Ты сложил обрывки воспоминаний — в углу лежал старый билет (+2).");
                }
                break;
            case 3:
                if(food>0){
                    setAnim("eat",0.7f); sfx("pickup"); food--; ticketsEarned+=3; sanity=clamp(sanity+10);
                    passTrust++; helpedCount++;
                    floatText(px,300,"+3 билета · доверие",0xFFE8B34B);
                    msg("Ты отдал еду пассажиру — он запомнит добро и отдал обрывок билета.");
                } else {
                    setAnim("no",0.5f); sfx("no"); sanity=clamp(sanity-6); passFear++; abandonedCount++;
                    floatText(px,300,"-6 рассудок",0xFFFF6E64);
                    msg("Пассажир просит еды, а у тебя пусто. Стыдно и холодно.");
                }
                break;
            case 4:
                if(rnd.nextFloat()<0.45f){
                    hp-=9; hurtT=0.5f; setAnim("hurt",0.5f); sfx("hurt"); vibrateMs=70; shakeT=0.2f;
                    bleeding=true; hurtHand=true;
                    screenFlashT=0.14f; screenFlashColor=0x44CC2222;
                    floatText(px,280,"-9 ЛОВУШКА (КРОВЬ)",0xFFFF6E64);
                    msg("Ловушка: стекло режет руку — кровь и слабее удар. Перевяжись!"); noise+=2f;
                } else {
                    setAnim("pickup",0.6f); sfx("pickup"); med++; floatText(px,300,"+ лекарство",0xFF9FD8C9);
                    msg("Проверил осторожно: лекарство, а не ловушка.");
                }
                if(hp<=0) die("Ловушка в купе "+(comp+1)+", вагон "+wagon+".", "Проверяя тайник, держи лекарство или ремень на случай ловушки.");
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
        Wagon w=cur();
        if(w!=null&&w.noteContinued[comp]){
            text+="\n\n"+Content.NOTE_POSTSCRIPTS[(wagon+comp+scenario)%Content.NOTE_POSTSCRIPTS.length];
        }
        if(meta.playerHandwriting!=null&&!meta.playerHandwriting.isEmpty()&&(wagon==meta.lastDeathWagon||wagon==startWagon)){
            text+="\n\nТвой собственный почерк:\n«"+meta.playerHandwriting+"»";
        }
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
        destX=-1; pendingAttack=false; vx=0;
        if(instantTransitions){
            hidden=!hidden; hideDir=0; hideBlend=hidden?1f:0f;
            if(hidden){ hidTotalCount++; mostHiddenWagon=wagon; fearHideCount++; }
            setAnim(hidden?"hide":"unhide",0.55f); sfx("hide");
            msg(hidden?"Ты под полкой. Выключи фонарь и затаи дыхание.":"Ты вылезаешь из-под полки.");
            return;
        }
        // Плавный физический переход с возможностью честной отмены на полпути!
        if(hideDir>0){
            hideDir=-1; setAnim("unhide",0.42f); sfx("hide");
            msg("Ты отменяешь прятки и возвращаешься из-под полки.");
        } else if(hideDir<0){
            hideDir=1; setAnim("hide",0.42f); sfx("hide");
            msg("Снова ныряешь под нижнюю полку.");
        } else if(!hidden){
            hideStartX=px; hideDir=1;
            hidTotalCount++; mostHiddenWagon=wagon; fearHideCount++;
            if(fearHideCount>=3&&!fearHideWarned){
                fearHideWarned=true;
                msg("Он приседает ниже — поезд запомнил, что ты часто прячешься.");
            } else {
                msg("Залезаешь под нижнюю полку… Выключи свет и не дыши.");
            }
            setAnim("hide",0.56f); sfx("hide");
        } else {
            hideDir=-1; hidden=false;
            setAnim("unhide",0.56f); sfx("hide");
            msg("Вылезаешь из-под полки.");
        }
    }

    public void useFood(){
        if(state!=PLAY&&state!=PAUSE)return;
        if(food<=0){ explainDisabled("food"); setAnim("no",0.45f); floatText(px,300,"НЕТ ЕДЫ",0xFFFF6E64); return; }
        food--; setAnim("eat",0.7f); sfx("eat");
        floatText(px,300,"+22 ЗД · СЫТОСТЬ",0xFF7BC47F);
        hp=clamp(hp+22); sanity=clamp(sanity+6); hunger=Math.max(0f,hunger-55f);
        msg("Ты ешь. Голод отступает. Вкус как дома.");
    }

    public void useMed(){
        if(state!=PLAY&&state!=PAUSE)return;
        if(med<=0){ explainDisabled("med"); setAnim("no",0.45f); floatText(px,300,"НЕТ ЛЕКАРСТВА",0xFFFF6E64); return; }
        med--; setAnim("med",0.7f); sfx("med");
        bleeding=false; limp=false; hurtHand=false;
        floatText(px,300,"+38 ЗД · ИСЦЕЛЁН",0xFF7BC47F);
        hp=clamp(hp+38); sanity=clamp(sanity+4);
        msg("Лекарство остановило кровь, боль в ноге и руке отступает.");
    }

    public void listen(){
        if(state!=PLAY&&state!=PAUSE)return;
        if(!meta.verbs[0]){ explainDisabled("listen"); setAnim("no",0.35f); return; }
        listenT=3f;
        int leftN=0, rightN=0;
        if(cur()!=null) for(Enemy e:cur().enemies) if(!e.dead&&e.loc!=comp){
            if(e.x<px) leftN++; else rightN++;
        }
        if(mWagon==wagon&&mLoc!=comp&&mState>=M_ENTER){
            recordSoundCue(mX<px?-1:1,"ТЯЖЁЛЫЕ ШАГИ · ОН",0xFFFF6E64,"step_ctrl");
            msg("За стеной тяжёлые сапоги и звон ключей — ОН рядом!");
        } else if(leftN+rightN>0){
            recordSoundCue(rightN>=leftN?1:-1,"ШАГИ ЗА СТЕНОЙ",0xFFFFC95C,"step_enemy");
            msg("За стеной: "+(leftN+rightN)+" x "+sc().enemyName.toLowerCase()+".");
        } else {
            recordSoundCue(0,"ТИХО ЗА СТЕНОЙ",0xFF9FE4D6,"step_pass");
            msg("За стеной тихо. Слишком тихо.");
        }
    }
    public void lockDoor(){
        if(state!=PLAY&&state!=PAUSE)return;
        if(comp<0){ explainDisabled("lock"); return; }
        if(!meta.verbs[1]){
            if("belt".equals(tool)){ useTool(); return; }
            setAnim("no",0.35f); explainDisabled("lock"); return;
        }
        doorLocked=!doorLocked; sfx("lock");
        msg(doorLocked?"Дверь купе заперта. Задержит его.":"Дверь открыта.");
    }
    public void barricade(){
        if(state!=PLAY&&state!=PAUSE)return;
        if(comp<0){ explainDisabled("barricade"); return; }
        if(!meta.verbs[4]){ setAnim("no",0.35f); explainDisabled("barricade"); return; }
        if(barricaded){ msg("Баррикада уже стоит у двери."); return; }
        if(food>0||weaponDur>0){
            if(weaponDur>0){ if(--weaponDur<=0){ weapon=""; weaponDmg=8; } }
            else food--;
            barricaded=true; sfx("lock");
            floatText(px,280,"БАРРИКАДА",0xFFE8B34B);
            msg("Баррикада у двери. Монстру придётся постараться.");
        } else {
            setAnim("no",0.4f); explainDisabled("barricade");
        }
    }

    public boolean trueEndingUnlocked(){
        int wins=0,truth=0;
        for(int i=0;i<5;i++){ if(meta.scenarioWin[i])wins++; truth+=meta.truth[i]; }
        return wins>=5||truth>=15;
    }
    public String assembledWagonZeroText(){
        StringBuilder sb=new StringBuilder();
        sb.append("Пять историй — одна жизнь. Твоя шестая. ");
        if(helpedCount>abandonedCount&&helpedCount>0)
            sb.append("Ты помог пассажирам (").append(helpedCount).append(" раз) — и они стоят вдоль перрона.\n");
        else if(stoleCount>0||abandonedCount>0)
            sb.append("Ты оставил позади (").append(abandonedCount).append(") и брал чужое (").append(stoleCount).append(") — лица в окнах молчат.\n");
        else
            sb.append("Ты шёл тихо, не прося милости ни у кого в поезде.\n");
        if(hidTotalCount>=3&&mostHiddenWagon>0)
            sb.append("Ты прятался ").append(hidTotalCount).append(" раз — чаще всего у вагона ").append(mostHiddenWagon).append(". ");
        if(keptLightOffSec>=25f)
            sb.append("Ты не боялся темноты (").append((int)keptLightOffSec).append(" с без света). ");
        else
            sb.append("Ты держался за луч фонаря до самого конца. ");
        sb.append("Забегов в памяти: ").append(Math.max(1,meta.runs)).append(", смертей: ").append(meta.deaths).append(".\nТеперь билет целый. И не пробит.");
        return sb.toString();
    }
    public void wagonZero(){
        trueEnding=true; endingChoice=true; setState(EVENT); eventT=0.32f; sfx("horn");
        currentEvent=new Content.Event("Вагон 0",
            assembledWagonZeroText(),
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
        // #10, #17 Учёт отношений с пассажирами и моральной цены выборов.
        if(eff!=null){
            if(eff.contains("delay+1")){ passTrust++; helpedCount++; }
            else if(eff.contains("delay-1")){
                if(eff.contains("food+1")||eff.contains("med+1")||eff.contains("bat+")){ passGrudge++; stoleCount++; }
                else { passFear++; abandonedCount++; }
            }
        }
        applyEffect(eff);
        currentEvent=null; setState(PLAY);
        if(hp<=0) die("Событие в вагоне "+wagon+" оказалось последним.", "Читай последствия выбора — некоторые события бьют и по здоровью.");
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
    private String deriveLesson(String cause){
        if(cause.contains("Контролёр")) return "Контролёр предупреждает нервным миганием фонаря — спрячься под полку, выключи свет и держи дыхание.";
        if(cause.contains("Рассудок")) return "В темноте рассудок тает быстрее: береги батарейки, пей чай у самовара и отдыхай в курилке.";
        if(cause.contains("Ловушка")) return "Проверяя тайник, держи лекарство или ремень на случай кровотечения.";
        if(cause.contains("Кровотечение")) return "Кровотечение снимается лекарством или ремнём из рюкзака (ПАУЗА).";
        if(cause.contains("убил тебя в бою")) return "Следи за замахом врага: кнопка УКЛОН./БЛОК справа спасает от тяжёлого удара.";
        return "В курилке между вагонами тепло, безопасно и сохраняется забег.";
    }
    public void die(String cause){ die(cause, deriveLesson(cause)); }
    public void die(String cause, String lesson){
        if(state==END)return;
        setState(END); won=false; setAnim("death",1.2f); sfx("death"); endTitle="ПОЕЗД ИДЁТ ДАЛЬШЕ";
        lastDeathLesson=(lesson==null||lesson.isEmpty())?deriveLesson(cause):lesson;
        endText="Причина смерти: "+cause+"\nМесто: "+where()+" из "+WAGONS+".\nНо поезд запомнил тебя: рюкзак, журнал и фрагменты правды остались.";
        meta.lastDeathWagon=wagon; meta.lastDeathScenario=scenario;
        meta.lostFood=Math.min(food,2); meta.lostMed=Math.min(med,1); meta.lostBat=(int)(battery/3);
        meta.addLearnedHint(lastDeathLesson);
        // #8 Память поезда: оставляем след, записку своим почерком и привычку для Контролёра.
        if(!tool.isEmpty()){ meta.droppedWagon=wagon; meta.droppedKind=tool; }
        else if(food>0){ meta.droppedWagon=wagon; meta.droppedKind="food"; }
        meta.playerHandwriting="Я дошёл до вагона "+wagon+". "+lastDeathLesson;
        if(fearHideCount>=fearRushCount&&fearHideCount>=2) meta.controllerMemory=1;
        else if(fearRushCount>=2) meta.controllerMemory=2;
        else if(fearLightSec>=60f) meta.controllerMemory=3;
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
        if(btnBounceT>0)btnBounceT=Math.max(0f,btnBounceT-dt);
        if(btnFlashT>0)btnFlashT=Math.max(0f,btnFlashT-dt);
        if(soundCueT>0)soundCueT=Math.max(0f,soundCueT-dt);
        if(stationFlashT>0)stationFlashT=Math.max(0f,stationFlashT-dt);
        if(quietMomentT>0)quietMomentT=Math.max(0f,quietMomentT-dt);
        if(pickupBlend>0)pickupBlend=Math.max(0f,pickupBlend-dt);

        // Плавная анимация подшаг -> удар -> возврат.
        if(attackT>0){
            float p=1f-attackT/Math.max(0.01f,attackDur);
            if(p<0.28f) attackOffsetX=facing*(52f*(p/0.28f));
            else if(p<0.60f) attackOffsetX=facing*52f;
            else attackOffsetX=facing*(52f*(1f-(p-0.60f)/0.40f));
        } else attackOffsetX=0f;

        // Конечный запас дыхания под полкой (#34).
        if(state==PLAY){
            if(hidden&&holdingBreath){
                breathReserve=Math.max(0f,breathReserve-dt*18f);
                breathT=breathReserve/18f;
                if(breathReserve<=0f){
                    holdingBreath=false; breathT=0f; breathExhaustT=2.4f;
                    noise+=2.6f; shakeT=0.25f; vibrateMs=85; sfx("gasp");
                    floatText(px,455,"ХАА! ЗАХЛЕБНУЛСЯ!",0xFFFF6B5E);
                    msg("Воздух кончился — ты шумно вдохнул! Он услышал!");
                }
            } else {
                if(breathExhaustT>0f) breathExhaustT=Math.max(0f,breathExhaustT-dt);
                breathReserve=Math.min(100f,breathReserve+dt*26f);
                if(!holdingBreath) breathT=0f;
            }
        }

        // Буфер касаний (#27): сбрасываем таймер и исполняем буферизованную кнопку сразу по готовности.
        if(queuedBtnT>0f){
            queuedBtnT-=dt;
            if(state==PLAY&&doorAnimT<=0f&&hitStopT<=0f&&queuedBtnId!=null){
                String qid=queuedBtnId; queuedBtnId=null; queuedBtnT=0f;
                handleButton(qid);
            } else if(queuedBtnT<=0f){ queuedBtnId=null; }
        }

        // Плавная камера прокручиваемого коридора.
        if(comp<0&&!smoking){
            float targetCam=Math.max(0f,Math.min(WORLD_W-1280f,displayPx-640f));
            camX+=(targetCam-camX)*Math.min(1f,dt*9f);
        } else camX=0f;

        // Плавный физический переход пряток под полку (#5 — без телепорта, отменяемый).
        if(hideDir!=0){
            hideBlend+=hideDir*(dt/0.56f);
            if(hideBlend>=1f){ hideBlend=1f; hideDir=0; hidden=true; }
            else if(hideBlend<=0f){ hideBlend=0f; hideDir=0; hidden=false; }
        }

        // Плавное смешивание idle <-> walk и редкое оглядывание героя в покое (#4).
        float targetMove=(moving&&!hidden&&hideDir==0)?1f:0f;
        moveBlend+=(targetMove-moveBlend)*Math.min(1f,dt*(targetMove>moveBlend?6.5f:5.5f));
        if(Math.abs(moveBlend)<0.01f&&targetMove==0f) moveBlend=0f;
        float mTargetMove=(mWagon==wagon&&(mState==M_ENTER||mState==M_STALK||mState==M_LEAVE||(mState==M_SEARCH&&Math.abs(340f-mX)>15f)))?1f:0f;
        mMoveBlend+=(mTargetMove-mMoveBlend)*Math.min(1f,dt*6.0f);
        if(state==PLAY&&!moving&&!hidden&&hideDir==0&&attackT<=0){
            idleTimer+=dt;
            if(glanceT>0){ glanceT=Math.max(0f,glanceT-dt); }
            else if(idleTimer>2.6f&&(idleTimer%4.0f)<dt*1.5f){
                glanceT=1.0f; glanceDir=rnd.nextBoolean()?-1:1;
            }
        } else { idleTimer=0f; glanceT=0f; }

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
            if(e.guardT>0)e.guardT=Math.max(0f,e.guardT-dt);
            if(e.blendT>0)e.blendT=Math.max(0f,e.blendT-dt);
            if(e.lureT>0)e.lureT=Math.max(0f,e.lureT-dt);
            float eTgtMove=(!e.dead&&e.loc==comp&&(e.animState==E_WALK||e.animState==E_SEARCH))?1f:0f;
            e.moveBlend+=(eTgtMove-e.moveBlend)*Math.min(1f,dt*6.0f);
            if(Math.abs(e.moveBlend)<0.01f&&eTgtMove==0f) e.moveBlend=0f;
            if(e.dead&&e.deathT>0)e.deathT=Math.max(0,e.deathT-dt);
            if(Math.abs(e.vx)>1f){
                float prevEx=e.x;
                float bMax=e.loc<0?MAX_CORR_PX:MAX_PX;
                float bMin=e.loc<0?MIN_CORR_PX:MIN_PX;
                e.x=Math.max(bMin,Math.min(bMax,e.x+e.vx*dt));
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

        if(smoking){ sanity=clamp(sanity+dt*2.2f); stamina=Math.min(100,stamina+dt*24f); cold=Math.max(0f,cold-dt*12f); }
        // #14 Цикл погоды за окном.
        weatherT-=dt;
        if(weatherT<=0f) cycleWeather();
        // #7 Живой поезд (пассажиры двигаются, вещи и записки меняются без игрока).
        tickLivingTrain(dt);
        if(destX>=0&&!hidden&&hideDir==0){
            float dist=destX-px;
            if(Math.abs(dist)<18f){
                destX=-1;
                if(pendingAttack){
                    pendingAttack=false; Enemy near=nearestEnemy();
                    if(near!=null&&Math.abs(near.x-px)<=weaponReach()+22f){ facing=near.x>=px?1:-1; attack(); }
                    else if(near!=null){ floatText(px,300,"Враг отступил",0xFFCFC7B8); }
                } else if(destAction){ destAction=false; pendingTargetKind=Target.T_NONE; action(); }
            } else move(dist>0?1:-1,dt*(pendingAttack?1.22f:1.0f));
        }

        float d=difficulty(wagon);
        Wagon w=cur();
        if(w==null) return;

        // Медленный честный разряд фонаря: 100% на ~6.0 минут (0.28/с) без улучшений,
        // до ~10.4 минут (0.16/с) на уровне 3.
        if(flashlight&&battery>0){
            float batRate=(0.28f-meta.upgrades[0]*0.04f)*(w.anomaly==3?1.5f:1f);
            battery=Math.max(0,battery-dt*batRate);
            if(!smoking){
                fearLightSec+=dt;
                if(fearLightSec>=110f&&!fearLightWarned){
                    fearLightWarned=true;
                    msg("Темнота тянется к лучу фонаря. Иногда безопаснее идти в темноте.");
                }
            }
        } else if(!smoking){
            keptLightOffSec+=dt;
        }
        if(battery<=0&&flashlight){
            flashlight=false;
            msg(batteries>0?"Фонарь погас! Нажми «БАТАР.» справа внизу.":"Батарейки сели. В темноте рассудок тает быстрее.");
        }

        // #15 Система тела героя: холод, голод, кровотечение, пар изо рта.
        if(!smoking){
            float coldRate=(weather==W_SNOW?0.58f:(weather==W_TUNNEL?0.44f:0.32f));
            cold=clamp(cold+dt*coldRate);
            hunger=clamp(hunger+dt*0.22f);
            if(cold>38f){
                breathVaporT-=dt;
                if(breathVaporT<=0f){
                    breathVaporT=1.45f;
                    particles.add(new Particle(px+facing*24,492,facing*24,-18,0x88E6F2FF,0.85f,6.5f));
                }
            }
            if(bleeding){
                hp-=dt*0.38f;
                bleedParticleT-=dt;
                if(bleedParticleT<=0f){
                    bleedParticleT=0.75f;
                    particles.add(new Particle(px,595,(rnd.nextFloat()-0.5f)*18,35,0xCCAA1E1E,0.60f,3.6f));
                }
            }
        }

        float sanDrain=(flashlight?0.08f:0.48f)+d*0.20f-meta.upgrades[3]*0.04f;
        if(!flashlight&&meta.chosenKeepsake==2) sanDrain*=0.75f;
        if(weather==W_TUNNEL&&!flashlight) sanDrain*=1.25f;
        if(w.anomaly==1) sanDrain*=1.8f;
        if(hidden) sanDrain+=0.25f;
        if(smoking||quietMomentT>0f) sanDrain=0f;
        sanity=clamp(sanity-dt*Math.max(0f,sanDrain));
        if(sanity<=0&&!smoking) hp-=dt*1.5f;
        float maxStam=hunger>65f?74f:100f;
        float stamRegen=(w.anomaly==1?8f:14f)*(cold>55f?0.75f:1f);
        stamina=Math.min(maxStam,stamina+dt*stamRegen);
        noise=Math.max(0,noise-dt*0.14f);
        if(hp<=0){
            String c=bleeding?"Кровотечение ("+where()+") не остановлено.":(sanity<=0?"Рассудок не выдержал ("+where()+"). Темнота и аномалии съели тебя.":"Здоровье кончилось ("+where()+").");
            die(c);
            return;
        }

        // Разводим живых врагов, чтобы они не слипались.
        for(int i=0;i<w.enemies.size();i++){
            Enemy a=w.enemies.get(i); if(a.dead||a.sleeping||a.onRack)continue;
            for(int j=i+1;j<w.enemies.size();j++){
                Enemy b=w.enemies.get(j); if(b.dead||b.loc!=a.loc||b.sleeping||b.onRack)continue;
                float sep=b.x-a.x;
                if(Math.abs(sep)<58){
                    float push=(58-Math.abs(sep))*0.5f*(sep>=0?1:-1);
                    float bMax=a.loc<0?MAX_CORR_PX:MAX_PX;
                    float bMin=a.loc<0?MIN_CORR_PX:MIN_PX;
                    a.x=Math.max(bMin,Math.min(bMax,a.x-push*dt*4));
                    b.x=Math.max(bMin,Math.min(bMax,b.x+push*dt*4));
                }
            }
        }

        for(Enemy e:w.enemies){
            if(smoking) break;
            if(updateEnemy(e,dt,w,d)) return;
        }
        tickMonster(dt,d);
    }

    // #7 Живой поезд: без игрока пассажиры переходят, записки дописываются, неключевой лут сдвигается.
    public void tickLivingTrain(float dt){
        if(smoking||cur()==null) return;
        livingTrainT-=dt;
        if(livingTrainT>0f) return;
        livingTrainT=20f+rnd.nextFloat()*12f;
        Wagon w=cur();
        int c=rnd.nextInt(COMPS);
        if(c==comp) return;
        int roll=rnd.nextInt(3);
        if(roll==0){
            w.passenger[c]=(w.passenger[c]+1)%Content.COMP_PASSENGER.length;
            w.justLeft[c]=true;
        } else if(roll==1){
            w.noteContinued[c]=true;
        } else {
            for(Loot l:w.loot){
                if(!l.taken&&!"key".equals(l.kind)&&!"backpack".equals(l.kind)&&l.comp==c){
                    int dst=(c+1+rnd.nextInt(COMPS-1))%COMPS;
                    if(!w.compLocked[dst]){ l.comp=dst; if(l.comp!=comp) w.justLeft[c]=true; }
                    break;
                }
            }
        }
    }

    // Полноценная машина анимационных состояний врагов: шаг синхронизирован с walkPhase.
    boolean updateEnemy(Enemy e, float dt, Wagon w, float d){
        if(e.dead||e.loc!=comp) return false;
        e.atkCd=Math.max(0,e.atkCd-dt);
        // Спящие / замаскированные / висящие на полке твари (#40) просыпаются честно с телеграфом!
        if(e.sleeping){
            if((flashlight&&battery>0&&Math.abs(px-e.x)<220f)||noise>2.0f){
                e.sleeping=false; e.facing=px>=e.x?1:-1; e.setAnimState(E_ALERT,0.85f);
                sfx("windup"); floatText(e.x,220,"ПРОСНУЛСЯ!",0xFFFF6B5E);
                msg("Свет/шум разбудил тварь на верхней полке!");
            }
            return false;
        }
        if(e.disguised){
            if(Math.abs(px-e.x)<150f){
                e.disguised=false; e.facing=px>=e.x?1:-1; e.setAnimState(E_ALERT,0.85f);
                sfx("windup"); floatText(e.x,220,"ЭТО НЕ ЧЕЛОВЕК!",0xFFFF6B5E);
                msg("Пассажир встаёт с рыком — это не человек!");
            }
            return false;
        }
        if(e.onRack){
            if(Math.abs(px-e.x)<230f){
                e.onRack=false; e.facing=px>=e.x?1:-1; e.setAnimState(E_ALERT,0.85f);
                sfx("windup"); floatText(e.x,220,"СВЕРХУ!",0xFFFF6B5E);
                msg("С багажной полки срывается тварь!");
            }
            return false;
        }
        if(e.staggerT>0){
            e.setAnimState(E_STAGGER,e.staggerT); e.windup=0; return false;
        }
        if(e.animState==E_APPEAR){
            e.stateT-=dt;
            if(e.stateT<=0){ e.setAnimState(E_IDLE,0.45f); }
            return false;
        }
        if(e.lureT>0){
            float dxL=e.lureX-e.x;
            if(Math.abs(dxL)>16f){
                e.setAnimState(E_WALK,e.lureT);
                float step=Math.signum(dxL)*Math.min(Math.abs(dxL),e.speed*0.9f*dt);
                if(Math.abs(step)>0.01f) e.facing=step>0?1:-1;
                e.x=Math.max(75,Math.min(925,e.x+step));
                e.walkPhase+=Math.abs(step)/52f;
            } else { e.setAnimState(E_SEARCH,e.lureT); }
            return false;
        }
        if(hidden){
            // Под полкой враги теряют героя и бродят, ищут.
            e.windup=Math.max(0,e.windup-dt*2f);
            e.setAnimState(E_SEARCH,0.5f);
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
            if(e.stateT<=0){ e.setAnimState(E_IDLE,0.25f); }
            return false;
        }
        float dist=e.x-px;
        float absDist=Math.abs(dist);
        if(e.noticeT<=0&&absDist<420f){
            e.noticeT=1f; e.facing=px>=e.x?1:-1; e.setAnimState(E_ALERT,0.35f); return false;
        }
        if(e.animState==E_ALERT){
            e.facing=px>=e.x?1:-1;
            e.stateT-=dt;
            if(e.stateT<=0) e.setAnimState(E_WALK,0f);
            return false;
        }
        boolean recognized=meta.truth[scenario]>=2||meta.runs>=2;
        float baseWind=scenario==3?0.95f:(scenario==2?0.52f:0.64f);
        float needWind=recognized?baseWind+0.18f:baseWind;
        if(e.animState==E_WINDUP){
            e.facing=px>=e.x?1:-1;
            e.windup+=dt;
            e.stateT=Math.max(0,needWind-e.windup);
            if(absDist>118f||dodgeT>0.1f){
                e.windup=0; e.atkCd=0.95f; e.setAnimState(E_MISS,scenario==2?0.65f:0.38f);
                sfx("miss");
                floatText(px,255,"УШЁЛ!",0xFF7BC47F);
                msg(scenario==2?"Она пролетела мимо и открылась для удара!":"Ты успел уйти от замаха!");
                return false;
            }
            if(e.windup>=needWind){
                e.windup=0; e.atkCd=1.12f; e.lungeT=0.25f; e.setAnimState(E_STRIKE,0.28f);
                e.facing=px>=e.x?1:-1;
                float dmg=blockT>0?e.dmg*0.35f:(scenario==3?e.dmg*1.25f:e.dmg);
                hp-=dmg; sanity=clamp(sanity-(dmg>0?3:0));
                if(blockT<=0&&rnd.nextFloat()<0.22f) bleeding=true;
                if(blockT<=0&&hp<50f&&rnd.nextFloat()<0.45f) limp=true;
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
            e.facing=px>=e.x?1:-1; e.setAnimState(E_WINDUP,needWind); e.windup=0f; sfx("windup"); return false;
        }
        // Преследование: направление и скорость шага строго совпадают с walkPhase.
        float flashSlow=scenario==1?0.36f:(meta.chosenKeepsake==3?0.45f:0.62f);
        float sp=e.speed*(scenario==1?1.18f:(scenario==3?0.82f:1f))*(w.anomaly==1?0.62f:1f)*(flashlight&&absDist<280?flashSlow:1f);
        if(absDist>62f){
            e.setAnimState(E_WALK,0f);
            float step=-Math.signum(dist)*Math.min(absDist-60f,sp*dt);
            if(Math.abs(step)>0.01f) e.facing=step>0?1:-1;
            e.x=Math.max(minPx(),Math.min(maxPx(),e.x+step));
            e.walkPhase+=Math.abs(step)/52f;
        } else {
            e.facing=px>=e.x?1:-1;
            e.setAnimState(E_IDLE,0f);
        }
        return false;
    }

    // Редкое напряжённое появление Контролёра как событие с честным предупреждением фонаря.
    void tickMonster(float dt,float d){
        if(graceT>0||smoking||wagon==startWagon||quietMomentT>0f){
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
                    recordSoundCue(px>500?-1:1,"ТЯЖЁЛЫЕ ШАГИ · ОН",0xFFA8D8FF,"monster_warn");
                    msg("Фонарь нервно мигает... Это не батарейка — ОН близко!");
                }
                break;
            case M_WARNING:
                mStateT-=dt;
                if(mStateT<=0){
                    mState=M_ENTER; mAppearances++; mDodgeCount=0;
                    mWagon=wagon; mStateT=0.8f; mLeaving=false;
                    mLoc=(comp>=0?comp:-1);
                    mX=(comp>=0?EXIT_X-20f:(px>centerWorldX()?LEFT_EXIT_X+25f:RIGHT_EXIT_X-25f));
                    mFacing=(comp>=0?-1:(mX<px?1:-1));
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
                    if(!mWarned){
                        mWarned=true;
                        recordSoundCue(1,"ШАГИ И КЛЮЧИ У ДВЕРИ",0xFFFF6E64,"step_ctrl");
                        msg("Он у двери купе. Фонарь качается. Прячься под полку!");
                    }
                    if(mEnterT>=2.6f){
                        mEnterT=0f; mWarned=false; mLoc=comp;
                        mX=(comp>=0?EXIT_X-20f:DOOR_X[Math.max(0,Math.min(COMPS-1,lastComp))]);
                        mFacing=(comp>=0?-1:(px>=mX?1:-1));
                        sfx("door");
                    }
                } else if(hidden){
                    mState=M_SEARCH; mStateT=2.2f+(fearHideCount>=3?0.7f:0f); mChecked=false;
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
                        mX=Math.max(minPx(),Math.min(maxPx(),mX-Math.signum(px-mX==0?1:px-mX)*42f));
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
                float targetX=(mLoc>=0?EXIT_X-10f:(px>centerWorldX()?RIGHT_EXIT_X-25f:LEFT_EXIT_X+25f));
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

    // ---------- Сериализация активного забега (V3 + совместимость с V1 и V2) ----------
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
        sb.append("V4|").append(scenario).append('|').append(wagon).append('|').append(startWagon).append('|')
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
            for(int c=0;c<COMPS;c++) sb.append(',').append(w.decor[c]);
            for(int c=0;c<COMPS;c++) sb.append(',').append(w.sign[c]);
            for(int c=0;c<COMPS;c++) sb.append(',').append(w.passenger[c]);
            for(int c=0;c<COMPS;c++) sb.append(',').append(w.doorDamage[c]);
            for(int c=0;c<COMPS;c++) sb.append(',').append(w.compAction[c]);
            for(int c=0;c<COMPS;c++) sb.append(',').append(w.compActionDone[c]?1:0);
            for(int c=0;c<COMPS;c++) sb.append(',').append(w.compEventDone[c]?1:0);
            for(int c=0;c<COMPS;c++) sb.append(',').append(w.chalk[c]?1:0);
            for(int c=0;c<COMPS;c++) sb.append(',').append(w.justLeft[c]?1:0);
            for(int c=0;c<COMPS;c++) sb.append(',').append(w.noteContinued[c]?1:0);
            for(int c=0;c<COMPS;c++) sb.append(',').append(w.teaDone[c]?1:0);
            for(int c=0;c<COMPS;c++) sb.append(',').append(w.oldChalk[c]?1:0);
            sb.append(',').append(w.doorStuck?1:0);
            // V4 расширение вагона: тема, щиток, замки купе, стук, окна, NPC
            sb.append(',').append(w.theme).append(',').append(w.fuseBroken?1:0).append(',').append(w.fuseFixed?1:0);
            for(int c=0;c<COMPS;c++) sb.append(',').append(w.compLocked[c]?1:0);
            for(int c=0;c<COMPS;c++) sb.append(',').append(w.knocked[c]?1:0);
            for(int c=0;c<COMPS;c++) sb.append(',').append(w.windowChecked[c]?1:0);
            for(int c=0;c<COMPS;c++) sb.append(',').append(w.npcIdx[c]);
            for(int c=0;c<COMPS;c++) sb.append(',').append(w.npcTalked[c]?1:0);
            for(int c=0;c<COMPS;c++) sb.append(',').append(w.npcTraded[c]?1:0);
            sb.append('#');
            for(int i=0;i<w.enemies.size();i++){
                Enemy e=w.enemies.get(i);
                if(i>0) sb.append(':');
                sb.append(e.loc).append('~').append(e.x).append('~').append(e.hp).append('~')
                  .append(e.maxHp).append('~').append(e.speed).append('~').append(e.dmg).append('~')
                  .append(e.dead?1:0).append('~').append(e.animState).append('~').append(e.stateT)
                  .append('~').append(e.facing).append('~').append(e.kind)
                  .append('~').append(e.sleeping?1:0).append('~').append(e.disguised?1:0).append('~').append(e.onRack?1:0);
            }
            sb.append('#');
            for(int i=0;i<w.loot.size();i++){
                Loot l=w.loot.get(i);
                if(i>0) sb.append(':');
                sb.append(l.comp).append('~').append(l.x).append('~').append(l.kind).append('~').append(l.taken?1:0);
            }
        }
        sb.append('|').append(hideBlend).append(',').append(hideDir).append(',').append(hideStartX)
          .append(',').append(doorAnimT).append(',').append(doorAnimKind).append(',').append(doorAnimTarget)
          .append(',').append(cold).append(',').append(hunger).append(',').append(bleeding?1:0)
          .append(',').append(limp?1:0).append(',').append(hurtHand?1:0)
          .append(',').append(weather).append(',').append(weatherT).append(',').append(enc(tool))
          .append(',').append(passTrust).append(',').append(passFear).append(',').append(passGrudge)
          .append(',').append(helpedCount).append(',').append(stoleCount).append(',').append(abandonedCount)
          .append(',').append(fearHideCount).append(',').append(fearRushCount).append(',').append(fearLightSec)
          .append(',').append(hidTotalCount).append(',').append(mostHiddenWagon)
          .append(',').append(keptLightOffSec).append(',').append(quietMomentT)
          .append(',').append(camX).append(',').append(breathReserve)
          .append(',').append(holdingBreath?1:0).append(',').append(breathExhaustT);
        return sb.toString();
    }
    public boolean restoreRun(String data){
        if(data==null||(!data.startsWith("V4|")&&!data.startsWith("V3|")&&!data.startsWith("V2|")&&!data.startsWith("V1|"))) return false;
        boolean v4=data.startsWith("V4|");
        boolean v3=v4||data.startsWith("V3|");
        boolean v2=v3||data.startsWith("V2|");
        int nComps=v4?COMPS:4;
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
            hideBlend=hidden?1f:0f; hideDir=0;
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
                    for(int c=0;c<nComps;c++) w.decor[c]=Integer.parseInt(f[j++]);
                    for(int c=0;c<nComps;c++) w.sign[c]=Integer.parseInt(f[j++]);
                    for(int c=0;c<nComps;c++) w.passenger[c]=Integer.parseInt(f[j++]);
                    for(int c=0;c<nComps;c++) w.doorDamage[c]=Integer.parseInt(f[j++]);
                    for(int c=0;c<nComps;c++) w.compAction[c]=Integer.parseInt(f[j++]);
                    for(int c=0;c<nComps;c++) w.compActionDone[c]=f[j++].equals("1");
                    for(int c=0;c<nComps;c++) w.compEventDone[c]=f[j++].equals("1");
                    for(int c=0;c<nComps;c++) w.chalk[c]=f[j++].equals("1");
                    if(v3&&j+nComps*4<f.length){
                        for(int c=0;c<nComps;c++) w.justLeft[c]=f[j++].equals("1");
                        for(int c=0;c<nComps;c++) w.noteContinued[c]=f[j++].equals("1");
                        for(int c=0;c<nComps;c++) w.teaDone[c]=f[j++].equals("1");
                        for(int c=0;c<nComps;c++) w.oldChalk[c]=f[j++].equals("1");
                        w.doorStuck=f[j++].equals("1");
                    }
                    if(v4&&j+2+COMPS*6<f.length){
                        w.theme=Math.max(0,Math.min(Content.CARRIAGE_THEMES.length-1,Integer.parseInt(f[j++])));
                        w.fuseBroken=f[j++].equals("1");
                        w.fuseFixed=f[j++].equals("1");
                        for(int c=0;c<COMPS;c++) w.compLocked[c]=f[j++].equals("1");
                        for(int c=0;c<COMPS;c++) w.knocked[c]=f[j++].equals("1");
                        for(int c=0;c<COMPS;c++) w.windowChecked[c]=f[j++].equals("1");
                        for(int c=0;c<COMPS;c++) w.npcIdx[c]=Math.max(-1,Math.min(3,Integer.parseInt(f[j++])));
                        for(int c=0;c<COMPS;c++) w.npcTalked[c]=f[j++].equals("1");
                        for(int c=0;c<COMPS;c++) w.npcTraded[c]=f[j++].equals("1");
                    } else {
                        w.theme=Math.abs(w.num)%Content.CARRIAGE_THEMES.length;
                    }
                    if(parts.length>1&&!parts[1].isEmpty()){
                        for(String es:parts[1].split(":")){
                            String[] ef=es.split("~");
                            Enemy e=new Enemy(Integer.parseInt(ef[0]),Float.parseFloat(ef[1]),Float.parseFloat(ef[2]),
                                Float.parseFloat(ef[4]),Float.parseFloat(ef[5]));
                            e.maxHp=Float.parseFloat(ef[3]); e.dead=ef[6].equals("1");
                            if(ef.length>8){ e.animState=Integer.parseInt(ef[7]); e.stateT=Float.parseFloat(ef[8]); }
                            if(ef.length>9){ e.facing=Integer.parseInt(ef[9])>=0?1:-1; }
                            if(ef.length>13){
                                e.kind=Integer.parseInt(ef[10]); e.sleeping=ef[11].equals("1");
                                e.disguised=ef[12].equals("1"); e.onRack=ef[13].equals("1");
                            }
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
            if(v3&&i<p.length&&!p[i].isEmpty()){
                String[] ex=p[i].split(",",-1); int k=0;
                if(ex.length>=27){
                    hideBlend=Math.max(0f,Math.min(1f,Float.parseFloat(ex[k++])));
                    hideDir=Math.max(-1,Math.min(1,Integer.parseInt(ex[k++])));
                    hideStartX=Math.max(MIN_PX,Math.min(MAX_PX,Float.parseFloat(ex[k++])));
                    doorAnimT=Math.max(0f,Math.min(2f,Float.parseFloat(ex[k++])));
                    doorAnimKind=Integer.parseInt(ex[k++]);
                    doorAnimTarget=Integer.parseInt(ex[k++]);
                    cold=clamp(Float.parseFloat(ex[k++]));
                    hunger=clamp(Float.parseFloat(ex[k++]));
                    bleeding=ex[k++].equals("1");
                    limp=ex[k++].equals("1");
                    hurtHand=ex[k++].equals("1");
                    weather=Math.max(0,Math.min(3,Integer.parseInt(ex[k++])));
                    weatherT=Math.max(1f,Math.min(60f,Float.parseFloat(ex[k++])));
                    tool=dec(ex[k++]);
                    passTrust=Math.max(0,Integer.parseInt(ex[k++]));
                    passFear=Math.max(0,Integer.parseInt(ex[k++]));
                    passGrudge=Math.max(0,Integer.parseInt(ex[k++]));
                    helpedCount=Math.max(0,Integer.parseInt(ex[k++]));
                    stoleCount=Math.max(0,Integer.parseInt(ex[k++]));
                    abandonedCount=Math.max(0,Integer.parseInt(ex[k++]));
                    fearHideCount=Math.max(0,Integer.parseInt(ex[k++]));
                    fearRushCount=Math.max(0,Integer.parseInt(ex[k++]));
                    fearLightSec=Math.max(0f,Float.parseFloat(ex[k++]));
                    hidTotalCount=Math.max(0,Integer.parseInt(ex[k++]));
                    mostHiddenWagon=Math.max(-1,Math.min(WAGONS,Integer.parseInt(ex[k++])));
                    keptLightOffSec=Math.max(0f,Float.parseFloat(ex[k++]));
                    quietMomentT=Math.max(0f,Float.parseFloat(ex[k++]));
                    if(v4&&ex.length>=31){
                        camX=Math.max(0f,Math.min(WORLD_W-1280f,Float.parseFloat(ex[k++])));
                        breathReserve=clamp(Float.parseFloat(ex[k++]));
                        holdingBreath=ex[k++].equals("1");
                        breathExhaustT=Math.max(0f,Float.parseFloat(ex[k++]));
                    }
                }
            }
            // Валидация и жёсткий clamp всех восстановленных полей (защита от битых сохранений).
            scenario=Math.max(0,Math.min(4,scenario));
            wagon=Math.max(1,Math.min(WAGONS,wagon));
            startWagon=Math.max(1,Math.min(WAGONS,startWagon));
            comp=Math.max(-1,Math.min(COMPS-1,comp));
            if(!v4&&comp<0&&!smoking){ px=Math.max(MIN_CORR_PX,Math.min(MAX_CORR_PX,px*2.2f)); }
            else { px=Math.max(minPx(),Math.min(maxPx(),px)); }
            displayPx=px; snapCamera();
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
