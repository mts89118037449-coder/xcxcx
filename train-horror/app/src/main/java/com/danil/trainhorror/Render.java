package com.danil.trainhorror;

import java.util.*;

// Отрисовка 1280x720. Детализированный pixel-art уровня Skyhill: фоны и спрайты
// из assets (превью v2), свет фонаря, тени, виньетка. Герой один на все пять
// историй. Контролёр — силуэт Смерти/перевозчика: тьма в форме проводника,
// горит только фонарь. Команды исполняют Canvas телефона и AWT офскрин одинаково.
public class Render {
    public static final int W=1280,H=720;
    static final int TEXT=0xFFF2EDE4, DIM=0xFFCFC7B8, RED=0xFFFF6E64, GREEN=0xFF7BC47F,
        GOLD=0xFFE8B34B, PANEL=0xD80D1118, BTN=0xB310141E;

    public static class Btn{ public String id,label; public float x,y,w,h; public boolean draw=true;
        Btn(String i,String l,float x,float y,float w,float h){id=i;label=l;this.x=x;this.y=y;this.w=w;this.h=h;}
        Btn zone(String i,float x,float y,float w,float h){id=i;label="";this.x=x;this.y=y;this.w=w;this.h=h;draw=false;return this;}
        public boolean hit(float px,float py){return px>=x&&px<=x+w&&py>=y&&py<=y+h;} }

    // Кнопки экрана: один источник правды для отрисовки и касаний.
    public static List<Btn> buttons(Game g){
        List<Btn> b=new ArrayList<>();
        if(g.state==Game.MENU){
            b.add(new Btn("start","▶  НОВЫЙ ЗАБЕГ",440,330,400,84));
            if(g.trueEndingUnlocked()) b.add(new Btn("wagon0","ВАГОН 0 — ИСТИННЫЙ ФИНАЛ",340,500,600,56));
            b.add(new Btn("keepsake","Памятная вещь: "+(g.meta.chosenKeepsake<0?"нет":Game.KEEPSAKE_NAMES[g.meta.chosenKeepsake]),340,428,600,64));
            for(int i=0;i<4;i++) b.add(new Btn("up"+i,Game.UPGRADE_NAMES[i]+" ур."+g.meta.upgrades[i]+" · "+(5+g.meta.upgrades[i]*5)+" обр.",60+i*305,560,285,64));
            for(int i=0;i<5;i++) b.add(new Btn("verb"+i,(g.meta.verbs[i]?"✓ ":"")+Game.VERB_NAMES[i]+" · "+Game.VERB_COST[i],40+i*248,640,232,56));
        } else if(g.state==Game.INTRO){
            b.add(new Btn("go","ВОЙТИ В ПОЕЗД",440,560,400,84));
        } else if(g.state==Game.EVENT){
            b.add(new Btn("ev0",g.currentEvent.a,140,470,1000,72));
            b.add(new Btn("ev1",g.currentEvent.b,140,556,1000,72));
            if(g.endingChoice) b.add(new Btn("ev2","Остаться в поезде навсегда",140,642,1000,64));
        } else if(g.state==Game.END){
            b.add(new Btn("menu","В МЕНЮ / ЖУРНАЛ ПРОВОДНИКА",340,560,600,84));
        } else if(g.state==Game.PLAY){
            // Без больших кнопок и без свайпов: бока экрана — движение нажатием,
            // объекты/враги нажимаются сами, в углу только маленькие иконки.
            b.add(new Btn("","",0,0,0,0).zone("left",0,86,430,H-86));
            b.add(new Btn("","",0,0,0,0).zone("right",850,86,430,H-86));
            b.add(new Btn("","",0,0,0,0).zone("center",430,86,420,H-86));
            b.add(new Btn("flash",g.flashlight?"☀":"☾",W-64,96,54,54));
            b.add(new Btn("journal","✦",W-64,158,54,54));
            b.add(new Btn("food","♥"+g.food,W-64,220,54,54));
            b.add(new Btn("med","✚"+g.med,W-64,282,54,54));
            if(g.gun&&g.ammo>0) b.add(new Btn("shoot","✹"+g.ammo,W-64,344,54,54));
            if(g.meta.verbs[0]) b.add(new Btn("listen","♪",10,96,54,54));
        }
        return b;
    }

    static void r(List<DrawCmd> o,float x,float y,float w,float h,int c){o.add(DrawCmd.rect(x,y,w,h,c));}
    static void t(List<DrawCmd> o,String s,float x,float y,int size,int c){o.add(DrawCmd.text(s,x,y,size,c,false,false));}
    static void tc(List<DrawCmd> o,String s,float x,float y,int size,int c){o.add(DrawCmd.text(s,x,y,size,c,true,true));}
    static void img(List<DrawCmd> o,String name,float x,float y,float w,float h,boolean flip,int alpha){
        o.add(DrawCmd.image(name,x,y,w,h,flip,alpha)); }
    static void wrap(List<DrawCmd> o,String s,float x,float y,int size,int c,int maxChars,float lh){
        for(String para:s.split("\n")){
            StringBuilder line=new StringBuilder();
            for(String word:para.split(" ")){
                if(line.length()+word.length()>maxChars){ t(o,line.toString(),x,y,size,c); y+=lh; line=new StringBuilder(); }
                if(line.length()>0)line.append(' '); line.append(word);
            }
            t(o,line.toString(),x,y,size,c); y+=lh;
        }
    }
    static float sx(float x){ return x/1000f*W; }
    // Спрайт ногами на floorY, центр cx. Тень под ногами.
    static void actor(List<DrawCmd> o,String name,float cx,float floorY,float h,float ratio,boolean flip,int alpha){
        float w=h*ratio;
        o.add(DrawCmd.ellipse(cx,floorY-4,w*0.42f,13,0x96000000));
        img(o,name,cx-w/2,floorY-h,w,h,flip,alpha);
    }
    static void glow(List<DrawCmd> o,float x,float y,float rad,int rgb,int alpha){
        for(int i=4;i>=1;i--) o.add(DrawCmd.circle(x,y,rad*i/4,((alpha/i)<<24)|rgb));
    }
    static void vignette(List<DrawCmd> o,int strength){
        for(int i=0;i<5;i++){
            int a=strength*(5-i)/5;
            r(o,0,i*14,W,14,(a<<24)); r(o,0,H-(i+1)*14,W,14,(a<<24));
            r(o,i*18,0,18,H,(a<<24)); r(o,W-(i+1)*18,0,18,H,(a<<24));
        }
    }
    // Маленькая плавающая иконка над объектом: тап по ней/объекту — взаимодействие.
    static void icon(Game g,List<DrawCmd> o,String emoji,float x,float y){
        float bob=(float)Math.sin(g.time*3.2f+x*0.01f)*5;
        o.add(DrawCmd.circle(x,y+bob,25,0xC810141E));
        o.add(DrawCmd.circle(x,y+bob,25,0x00000000));
        tc(o,emoji,x,y+bob+10,27,TEXT);
    }
    static void dust(Game g,List<DrawCmd> o){
        Random rr=new Random(7);
        for(int i=0;i<110;i++){
            float x=(rr.nextInt(W)+(int)(g.time*9))%W, y=90+rr.nextInt(550);
            r(o,x,y,2,2,0x50FFEED2);
        }
    }

    // Спрайты врагов по историям жизни: ветеран, жена, дочь, машинист, свой труп.
    static final int[] ENEMY_SPRITE={2,3,1,0,4};
    static final float[] ENEMY_RATIO={161f/256,169f/268,86f/196,156f/248,119f/252};

    public static List<DrawCmd> frame(Game g){
        List<DrawCmd> o=new ArrayList<>();
        switch(g.state){
            case Game.MENU: menu(g,o); break;
            case Game.INTRO: intro(g,o); break;
            case Game.END: end(g,o); break;
            default: play(g,o); if(g.state==Game.EVENT) event(g,o); break;
        }
        for(Btn b:buttons(g)){ if(!b.draw)continue;
            r(o,b.x,b.y,b.w,b.h,BTN);
            o.add(DrawCmd.line(b.x,b.y,b.x+b.w,b.y,0xE6C8A05A,2));
            o.add(DrawCmd.line(b.x,b.y+b.h,b.x+b.w,b.y+b.h,0xE6C8A05A,2));
            o.add(DrawCmd.line(b.x,b.y,b.x,b.y+b.h,0xE6C8A05A,2));
            o.add(DrawCmd.line(b.x+b.w,b.y,b.x+b.w,b.y+b.h,0xE6C8A05A,2));
            int size=b.w<=60?20:(b.h>=100?30:(b.label.length()>24?17:(b.w<240?19:23)));
            tc(o,b.label,b.x+b.w/2,b.y+b.h/2+size/3,size,TEXT);
        }
        return o;
    }

    static void play(Game g,List<DrawCmd> o){
        boolean comp=g.comp>=0;
        img(o,comp?"bg_compartment":"bg_corridor",0,0,W,H,false,255);
        r(o,0,0,W,H,0x38000A14);
        float floor=comp?660:648;
        Game.Wagon w=g.cur();
        if(!comp&&w!=null){
            for(int i=0;i<4;i++){
                float x=sx(Game.DOOR_X[i]);
                tc(o,"КУПЕ "+(i+1),x,122,20,w.chalk[i]?0xFFFFFFFF:0xB3CFC7B8);
                icon(g,o,"↪",x,205);
                if(w.chalk[i]) tc(o,"✕ мел",x,566,20,0xFFFFFFFF);
            }
            boolean locked=w.locked&&!w.unlocked;
            tc(o,"◀",30,380,36,DIM);
            tc(o,locked?"⚿":"▶",W-30,380,32,locked?RED:GREEN);
            if(w.shortcut){ tc(o,"СЛУЖ. ПЕРЕХОД",640,128,20,GOLD); icon(g,o,"⇪",640,205); }
            icon(g,o,"←",42,300); icon(g,o,locked?"⚿":"→",W-42,300);
        }
        // Находки: тёплое свечение и значок.
        if(w!=null) for(Game.Loot l:w.loot){
            if(l.taken||l.comp!=g.comp)continue;
            float x=sx(l.x);
            int c=l.kind.equals("memory")?GOLD:l.kind.equals("key")?0xFFFFD94D:
                  l.kind.equals("backpack")?0xFF9FD8C9:0xFFD8D2C4;
            float bob=(float)Math.sin(g.time*4+l.x)*4;
            glow(o,x,512+bob,44,0xFFC878,60);
            String em=l.kind.equals("memory")?"✦":l.kind.equals("key")?"⚿":
                l.kind.equals("backpack")?"▣":l.kind.equals("food")?"♥":
                l.kind.equals("med")?"✚":l.kind.equals("battery")?"⚡":
                l.kind.equals("gun")?"✹":l.kind.equals("ammo")?"••":"⚒";
            icon(g,o,em,x,478+bob);
        }
        if(comp&&!g.hidden){
            icon(g,o,"☾",170,520);          // полка: спрятаться
            icon(g,o,"✎",640,400);          // записка на столе
            icon(g,o,"↪",640,205);          // дверь: выйти
        }
        // Враги — отражения вины текущей истории.
        if(w!=null) for(Game.Enemy e:w.enemies){
            if(e.dead||e.loc!=g.comp)continue;
            float x=sx(e.x);
            int si=ENEMY_SPRITE[g.scenario];
            int fr=((int)(g.time*3+e.x))%2;
            float h=g.scenario==2?250:305; // дочь ниже остальных
            actor(o,"enemy"+si+"_"+fr,x,floor,h,ENEMY_RATIO[si],e.x>g.px,255);
            r(o,x-54,floor-h-26,108,10,0xC03A3A3A);
            r(o,x-54,floor-h-26,108*Math.max(0,e.hp/e.maxHp),10,0xFFE05252);
            icon(g,o,"⚔",x,floor-h-52);
            if(e.windup>0.15f) tc(o,"!",x+42,floor-h-36,46,RED);
        }
        // Он. Силуэт Смерти/перевозчика в форме проводника: тьма, фонарь, ключи.
        // Имени у него нет — пассажиры зовут его по-разному, игра не объясняет.
        if(g.mWagon==g.wagon&&g.mLoc==g.comp){
            float x=sx(g.mX);
            int fr=((int)(g.time*2.2f))%4; // медленные шаги
            float h=392, wid=h*220f/292;
            boolean flip=g.mX>g.px;
            // Холодная аура тьмы вокруг силуэта.
            glow(o,x,floor-h/2,165,0x0A1428,90);
            actor(o,"conductor"+fr,x,floor,h,220f/292,flip,255);
            // Фонарь перевозчика качается, как на реке.
            float sway=(float)Math.sin(g.time*1.7f)*7;
            float lx=x+(flip?-wid*0.42f:wid*0.42f)+sway, ly=floor-h*0.52f;
            glow(o,lx,ly,92,0xFFBE5A,80);
            tc(o,"ОН · билет не пробит",Math.max(170,Math.min(W-320,x)),floor-h-18,23,RED);
        }
        // Герой: один и тот же во всех пяти историях.
        float hx=sx(g.px);
        if(g.hidden){
            // Под нижней полкой: только глаза в темноте багажного отделения.
            float ex=comp?200:hx;
            r(o,ex-70,584,150,58,0xB3000000);
            o.add(DrawCmd.circle(ex-14,614,5,0xFFFFFFFF));
            o.add(DrawCmd.circle(ex+14,614,5,0xFFFFFFFF));
            tc(o,"ты под полкой. дыши тихо",ex,572,22,DIM);
        } else {
            int fr=g.attackT>0?2:((int)(g.walkT*7))%4;
            float lunge=g.attackT>0?g.facing*26*(g.attackT/0.28f):0;
            actor(o,"hero"+fr,hx+lunge,floor,312,171f/240,g.facing<0,255);
            if(g.weaponDur>0&&g.attackT>0)
                o.add(DrawCmd.line(hx+g.facing*40,floor-150,hx+g.facing*118,floor-215,0xFFD8D2C4,7));
            if(g.muzzleT>0) glow(o,hx+g.facing*105,floor-165,52,0xFFD94D,160);
        }
        // Свет фонаря героя / темнота без него.
        if(g.flashlight&&g.battery>0&&!g.hidden){
            float fx=hx+g.facing*70, fy=floor-170;
            o.add(DrawCmd.poly(new float[]{fx,fy,fx+g.facing*360,fy-120,fx+g.facing*360,fy+150},0x2EFFDC96));
            glow(o,fx,fy,86,0xFFE9B0,90);
        } else if(!g.hidden){
            r(o,0,86,W,H-86,0x8C000000);
            glow(o,hx,floor-150,130,0x8899AA,70);
        }
        if(g.sanity<30){ // галлюцинации по краям
            int si=ENEMY_SPRITE[g.scenario];
            actor(o,"enemy"+si+"_0",110,floor,300,ENEMY_RATIO[si],false,110);
            actor(o,"enemy"+si+"_1",W-110,floor,300,ENEMY_RATIO[si],true,110);
        }
        dust(g,o);
        vignette(o,120);
        if(g.hurtT>0) r(o,0,0,W,H,0x44AA1111);
        hud(g,o);
    }

    static void bar(List<DrawCmd> o,float x,float y,float w,float frac,int c,String label){
        r(o,x,y,w,22,0xE6181C26); r(o,x,y,w*Math.max(0,Math.min(1,frac)),22,c);
        t(o,label,x+8,y+17,17,0xFFFFFFFF);
    }
    static void hud(Game g,List<DrawCmd> o){
        r(o,0,0,W,86,0xD905080C);
        o.add(DrawCmd.line(0,86,W,86,0xFFC8A05A,2));
        t(o,"ВАГОН "+g.wagon+"/"+Game.WAGONS+(g.comp>=0?" · КУПЕ "+(g.comp+1):" · КОРИДОР"),24,32,24,TEXT);
        bar(o,24,48,190,g.hp/100f,0xFFE05252,"ЗДОР. "+(int)g.hp);
        bar(o,224,48,190,g.sanity/100f,0xFF9B7BD4,"РАСС. "+(int)g.sanity);
        bar(o,424,48,190,g.battery/100f,GOLD,"ФОНАРЬ "+(int)g.battery);
        bar(o,624,48,190,g.stamina/100f,0xFF7BC47F,"ВЫНОС. "+(int)g.stamina);
        int md=g.monsterDistance();
        String warn=md==0?"ОН В ЭТОМ ВАГОНЕ!":md==1?"Фонарь качается за стеной…":"Он: "+md+" ваг.";
        // Предупреждение справа, но не под кнопками еды/лекарства.
        tc(o,warn,1010,32,22,md<=1?RED:DIM);
        t(o,"ключей "+g.keys+" · ✦ "+g.memories+"/5 · "+(g.weapon.isEmpty()?"кулаки":g.weapon+" ×"+g.weaponDur),520,32,19,DIM);
        if(g.bannerT>0){ r(o,140,96,1000,54,0xE62A2118); tc(o,g.banner,640,132,24,GOLD); }
        if(g.msgT>0){ r(o,90,600,760,50,0xE6141822); wrap(o,g.message,110,634,23,TEXT,58,28); }
        String hint=g.actionHint();
        if(g.enemyHere()) hint="тап по врагу — удар · тап от врага — уклонение · удержание — блок";
        else if(g.hidden) hint="удержание — не дышать · тап — вылезти";
        else if(g.comp>=0) hint="тап по полке — спрятаться · тап по двери — выйти · бока экрана — идти";
        else if(hint.equals("Осмотреться")) hint="бока экрана — идти · тап по двери купе — войти";
        if(!hint.isEmpty()&&g.bannerT<=0) tc(o,hint,640,H-18,21,0xE6E8B34B);
    }

    static void menu(Game g,List<DrawCmd> o){
        img(o,"bg_menu",0,0,W,H,false,255);
        r(o,0,0,W,H,0x66050A12);
        // Силуэт перевозчика с фонарём у двери вагона.
        glow(o,1035,430,150,0xFFBE5A,90);
        actor(o,"conductor0",1035,660,430,220f/292,true,235);
        vignette(o,130);
        tc(o,"ПОЕЗД",640,118,92,TEXT);
        tc(o,"один герой · пять кусков одной жизни · 30 вагонов до локомотива",640,166,27,DIM);
        tc(o,"🎫 Обрывков билета: "+g.meta.tickets+"   Забегов: "+g.meta.runs+"   Побед: "+g.meta.wins+"   Смертей: "+g.meta.deaths,640,216,25,GOLD);
        // Журнал: билет собирается из пяти обрывков одной жизни.
        tc(o,"Журнал: твой билет из пяти обрывков одной жизни",640,250,21,DIM);
        StringBuilder j=new StringBuilder();
        for(int i=0;i<5;i++) j.append(Content.SCENARIOS[i].title).append(" ✦").append(g.meta.truth[i]).append("/5    ");
        tc(o,j.toString(),640,280,18,DIM);
        if(g.meta.lastDeathWagon>0)
            tc(o,"Поезд помнит: твой рюкзак ждёт в купе. Ты погиб у вагона "+g.meta.lastDeathWagon+".",640,310,21,0xFF9FD8C9);
        tc(o,"Прокачка — следствие воспоминаний. Глаголы открывают новые действия.",640,540,21,DIM);
    }
    static void intro(Game g,List<DrawCmd> o){
        img(o,"bg_compartment",0,0,W,H,false,255);
        r(o,0,0,W,H,0xA6050A12);
        actor(o,"hero0",180,660,330,171f/240,false,255);
        vignette(o,120);
        tc(o,g.sc().title,700,140,52,g.sc().accent);
        tc(o,g.sc().hero,700,188,27,DIM);
        wrap(o,g.sc().intro,380,244,28,TEXT,50,36);
        tc(o,"Старт: вагон "+g.startWagon+" из "+Game.WAGONS+". Чем ближе к локомотиву — тем страшнее.",700,500,25,GOLD);
        tc(o,"С собой: "+g.sc().startItem+(g.meta.chosenKeepsake>=0&&!Game.KEEPSAKE_NAMES[g.meta.chosenKeepsake].equals(g.sc().startItem)?" + "+Game.KEEPSAKE_NAMES[g.meta.chosenKeepsake]:""),700,532,23,DIM);
        if(g.meta.truth[g.scenario]>=1)
            tc(o,"Журнал: "+g.sc().enemyHints[Math.min(2,g.meta.truth[g.scenario]-1)],700,560,21,0xFF9FD8C9);
    }
    static void event(Game g,List<DrawCmd> o){
        r(o,0,0,W,H,0x8C000000);
        r(o,110,110,1060,330,PANEL); r(o,110,110,1060,6,g.sc().accent);
        tc(o,g.currentEvent.title,640,190,44,g.sc().accent);
        wrap(o,g.currentEvent.text,190,262,30,TEXT,56,42);
    }
    static void end(Game g,List<DrawCmd> o){
        img(o,"bg_menu",0,0,W,H,false,255);
        r(o,0,0,W,H,0xB3050A12);
        if(!g.won){ glow(o,1035,430,150,0xFFBE5A,90); actor(o,"conductor1",1035,660,430,220f/292,true,235); }
        vignette(o,130);
        tc(o,g.endTitle,640,170,58,g.won?GOLD:RED);
        wrap(o,g.endText,220,260,30,TEXT,54,42);
        tc(o,"🎫 Заработано обрывков билета: "+g.ticketsEarned+"   Всего: "+g.meta.tickets,640,500,28,GOLD);
        tc(o,"Журнал обновлён. Он по-прежнему собирает твой билет.",640,540,24,DIM);
    }
}
