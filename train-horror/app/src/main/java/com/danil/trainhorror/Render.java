package com.danil.trainhorror;

import java.util.*;

// Отрисовка в виртуальных координатах 1280x720 (альбомная ориентация).
// Пиксель-арт программный: спрайты — карты символов, палитры по сценарию.
public class Render {
    public static final int W=1280,H=720;
    static final int BG=0xFF0B0D12, WALL=0xFF232833, WALL2=0xFF2E3542, FLOOR=0xFF171B22,
        TRIM=0xFF8A6D3B, TEXT=0xFFF2EDE4, DIM=0xFFB9B2A4, RED=0xFFE05252, GREEN=0xFF7BC47F,
        BTN=0xFF2B3242, BTN2=0xFF3D4A63, GOLD=0xFFE8B34B;

    public static class Btn{ public String id,label; public float x,y,w,h;
        Btn(String i,String l,float x,float y,float w,float h){id=i;label=l;this.x=x;this.y=y;this.w=w;this.h=h;}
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
            b.add(new Btn("left","◀",24,556,130,130));
            b.add(new Btn("right","▶",170,556,130,130));
            b.add(new Btn("action","ДЕЙСТВИЕ",690,556,190,130));
            b.add(new Btn("attack","АТАКА",894,556,170,130));
            if(g.gun&&g.ammo>0) b.add(new Btn("shoot","ВЫСТРЕЛ "+g.ammo,1078,556,178,130));
            b.add(new Btn("flash",g.flashlight?"ФОНАРЬ ✓":"ФОНАРЬ",690,452,190,88));
            b.add(new Btn("hide",g.hidden?"ВЫЛЕЗТИ":"ПРЯТАТЬСЯ",894,452,170,88));
            if(g.meta.verbs[0]) b.add(new Btn("listen","СЛУШАТЬ",330,452,160,88));
            if(g.meta.verbs[1]&&g.comp>=0) b.add(new Btn("lock",g.doorLocked?"ОТКРЫТЬ ДВЕРЬ":"ЗАПЕРЕТЬ ДВЕРЬ",330,556,200,88));
            if(g.meta.verbs[4]&&g.comp>=0) b.add(new Btn("barricade","БАРРИКАДА",330,556,200,88));
            b.add(new Btn("food","🍞 ЕДА "+g.food,880,14,180,64));
            b.add(new Btn("med","💊 ЛЕК. "+g.med,1074,14,182,64));
        }
        return b;
    }

    static void r(List<DrawCmd> o,float x,float y,float w,float h,int c){o.add(DrawCmd.rect(x,y,w,h,c));}
    static void t(List<DrawCmd> o,String s,float x,float y,int size,int c){o.add(DrawCmd.text(s,x,y,size,c,false,false));}
    static void tc(List<DrawCmd> o,String s,float x,float y,int size,int c){o.add(DrawCmd.text(s,x,y,size,c,true,true));}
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
    // Пиксельный спрайт из карты символов, px — размер пикселя.
    static void sprite(List<DrawCmd> o,String[] map,float x,float y,float px,Map<Character,Integer> pal,boolean flip){
        for(int row=0;row<map.length;row++){
            String s=map[row];
            for(int col=0;col<s.length();col++){
                char ch=s.charAt(flip?s.length()-1-col:col);
                Integer c=pal.get(ch); if(c==null)continue;
                r(o,x+col*px,y+row*px,px+0.5f,px+0.5f,c);
            }
        }
    }
    static final String[] HERO={
        "....hhhh....","...hhhhhh...","...hssss h..".replace(" ",""),"...ssssss...","....ssss....",
        "..cccccccc..",".sccccccccs.",".sccckkccs..".replace("k","c"),"..cccccccc..","...pppppp...",
        "...pp..pp...","...pp..pp...","..bbb..bbb.."};
    static final String[] ENEMY={
        "....hhhh....","...hhhhhh...","...hwwwwh...","...wewwew...","....wwww....",
        "..cccccccc..",".wccccccccw.",".wccccccccw.","..cccccccc..","...pppppp...",
        "...pp..pp...","...pp..pp...","..bbb..bbb.."};
    // Маскот «Контролёр»: одинаковый во всех историях. Фуражка, лицо — пробитый
    // билет (дыра компостера вместо рта), фонарь в руке, связка ключей на поясе.
    static final String[] MONSTER={
        "....kkkkkk....","...kkkkkkkk...","...kkkkkkkk...","....wwwwww....",
        "....wewwew....","....ww..ww....","....wwwwww....",".....wwww.....",
        "...cccccccc...","..cccccccccc..",".wccccccccccwL",".wcccaacccccwL",
        ".wccccccccccwL","..cccccccccc..","..cccgcccccc..","...pppppppp...",
        "...ppp..ppp...","...ppp..ppp...","...ppp..ppp...","..bbbb..bbbb.."};

    static Map<Character,Integer> pal(int coat,int skin){
        Map<Character,Integer> m=new HashMap<>();
        m.put('h',0xFF151312); m.put('s',skin); m.put('c',coat); m.put('p',0xFF22262E);
        m.put('b',0xFF0E0E10); m.put('w',0xFFD8D2C4); m.put('e',0xFF101010); m.put('k',0xFF1B2436);
        m.put('a',0xFFE8B34B); m.put('g',0xFFFFD94D); m.put('L',0xFFFFD98A);
        return m;
    }

    public static List<DrawCmd> frame(Game g){
        List<DrawCmd> o=new ArrayList<>();
        r(o,0,0,W,H,BG);
        switch(g.state){
            case Game.MENU: menu(g,o); break;
            case Game.INTRO: intro(g,o); break;
            case Game.END: end(g,o); break;
            default: play(g,o); if(g.state==Game.EVENT) event(g,o); break;
        }
        for(Btn b:buttons(g)){
            r(o,b.x,b.y,b.w,b.h,BTN); r(o,b.x,b.y,b.w,4,BTN2);
            int size=b.h>=100?30:(b.label.length()>24?17:(b.w<240?19:23));
            tc(o,b.label,b.x+b.w/2,b.y+b.h/2+size/3,size,TEXT);
        }
        return o;
    }

    static void trainBackdrop(Game g,List<DrawCmd> o,boolean compartment){
        r(o,0,90,W,470,WALL);
        // Окна со снегом и луной.
        for(int i=0;i<5;i++){
            float x=60+i*250;
            r(o,x,140,190,190,0xFF0E1622); r(o,x,140,190,8,TRIM); r(o,x,322,190,8,TRIM);
            if(i==3)o.add(DrawCmd.circle(x+140,180,22,0xFFE8E4D8));
            Random rr=new Random(i*77+(int)(g.time*2));
            for(int s=0;s<26;s++) r(o,x+rr.nextInt(180),145+rr.nextInt(175),3,3,0xFFDDE6F2);
            r(o,x,250,190,80,0xFF16202E); // тёмный лес за окном
        }
        r(o,0,430,W,130,FLOOR);
        for(int i=0;i<16;i++) r(o,i*84,430,4,130,0xFF10131A);
        r(o,0,90,W,10,TRIM);
        // Лампы: мерцают, в аномалии «обратный свет» почти гаснут.
        boolean dark=g.cur()!=null&&g.cur().anomaly==3;
        for(int i=0;i<4;i++){
            float x=170+i*320;
            boolean on=!dark&&((int)(g.time*7)+i)%9!=0;
            o.add(DrawCmd.circle(x,120,13,on?0xFFFFD98A:0xFF4A4232));
            if(on) o.add(DrawCmd.circle(x,120,44,0x22FFD98A));
        }
        if(compartment){
            // Две полки слева и справа, стол, багажное отделение под нижней полкой.
            for(int side=0;side<2;side++){
                float x=side==0?70:930;
                r(o,x,300,280,26,0xFF5B4632); r(o,x,300,280,8,0xFF7A5F42); // верхняя полка
                r(o,x,452,280,30,0xFF6B4E35); r(o,x,452,280,8,0xFF8A6A48); // нижняя полка
                r(o,x+8,482,264,66,0xFF0A0C10);                              // багажное отделение
                r(o,x+16,312,70,20,0xFFD8D2C4); r(o,x+16,424,70,24,0xFFD8D2C4); // подушки
            }
            r(o,560,430,170,16,0xFF5B4632); r(o,630,446,14,90,0xFF3E2F20); // стол
            r(o,600,404,26,26,0xFFB9B2A4); // термос/чашка
        } else {
            // Двери купе.
            for(int i=0;i<4;i++){
                float x=Game.DOOR_X[i]/1000f*W-62;
                r(o,x,210,124,330,0xFF3A2E22); r(o,x+8,220,108,150,0xFF241B12);
                o.add(DrawCmd.circle(x+102,390,7,GOLD));
                tc(o,"КУПЕ "+(i+1),x+62,200,24,g.cur()!=null&&g.cur().chalk[i]?0xFFFFFFFF:DIM);
                if(g.cur()!=null&&g.cur().chalk[i]) tc(o,"✕ мел",x+62,566,20,0xFFFFFFFF);
            }
            // Переходы по краям.
            r(o,0,200,54,340,0xFF101820); tc(o,"◀",27,380,34,DIM);
            boolean locked=g.cur()!=null&&g.cur().locked&&!g.cur().unlocked;
            r(o,W-54,200,54,340,locked?0xFF2A1414:0xFF101820);
            tc(o,locked?"🔒":"▶",W-27,380,30,locked?RED:GREEN);
            if(g.cur()!=null&&g.cur().shortcut){ r(o,600,210,80,330,0xFF14202A); tc(o,"СЛУЖ.",640,200,20,GOLD); }
        }
    }

    static float sx(float x){ return x/1000f*W; }

    static void play(Game g,List<DrawCmd> o){
        trainBackdrop(g,o,g.comp>=0);
        Game.Wagon w=g.cur();
        // Находки.
        if(w!=null) for(Game.Loot l:w.loot){
            if(l.taken||l.comp!=g.comp)continue;
            float x=sx(l.x);
            int c=l.kind.equals("memory")?GOLD:l.kind.equals("key")?0xFFFFD94D:
                  l.kind.equals("backpack")?0xFF9FD8C9:0xFFB9B2A4;
            float bob=(float)Math.sin(g.time*4+l.x)*4;
            r(o,x-16,500+bob,32,24,c); tc(o,l.kind.equals("memory")?"✦":l.kind.equals("key")?"⚿":"▣",x,492+bob,24,c);
        }
        // Враги сценария.
        if(w!=null) for(Game.Enemy e:w.enemies){
            if(e.dead||e.loc!=g.comp)continue;
            float x=sx(e.x);
            sprite(o,ENEMY,x-54,356,9,pal(g.sc().enemyColor,0xFFD8D2C4),e.x>g.px);
            r(o,x-54,340,108,10,0xFF3A3A3A); r(o,x-54,340,108*Math.max(0,e.hp/e.maxHp),10,RED);
            if(e.windup>0.15f) tc(o,"!",x,330,44,RED); // подсказка узнавания перед ударом
        }
        // Главный монстр.
        if(g.mWagon==g.wagon&&g.mLoc==g.comp){
            float x=sx(g.mX);
            sprite(o,MONSTER,x-70,232,10,pal(g.sc().monsterColor,0xFFD8D2C4),g.mX>g.px);
            r(o,x-22,322,44,12,g.sc().accent); // деталь сюжета: шарф/значок Контролёра
            o.add(DrawCmd.circle(x+76,352,26,0x33FFD98A)); // свет его фонаря
            o.add(DrawCmd.circle(x-16,282,5,RED)); o.add(DrawCmd.circle(x+16,282,5,RED));
            tc(o,"КОНТРОЛЁР · билет не пробит",x,220,23,RED);
        }
        // Герой (под полкой — только силуэт и глаза).
        float hx=sx(g.px);
        if(g.hidden){
            r(o,hx-52,492,104,44,0xFF05070A);
            o.add(DrawCmd.circle(hx-12,512,4,0xFFFFFFFF)); o.add(DrawCmd.circle(hx+12,512,4,0xFFFFFFFF));
            tc(o,"ты под полкой. дыши тихо",hx,478,22,DIM);
        } else {
            sprite(o,HERO,hx-54,356,9,pal(0xFF4A3B2E,0xFFE0BFA0),g.facing<0);
            if(g.weaponDur>0) o.add(DrawCmd.line(hx+g.facing*34,452,hx+g.facing*74,420,0xFFB9B2A4,7));
            if(g.gun) r(o,hx+g.facing*34-4,448,26,10,0xFF222222);
            if(g.muzzleT>0) o.add(DrawCmd.circle(hx+g.facing*86,450,20,0xFFFFD94D));
        }
        // Свет фонаря / темнота.
        if(g.flashlight&&g.battery>0){
            o.add(DrawCmd.circle(hx+g.facing*150,450,190,0x18FFE9B0));
            o.add(DrawCmd.circle(hx,450,120,0x14FFE9B0));
        } else {
            r(o,0,90,W,470,0x99000000);
            o.add(DrawCmd.circle(hx,450,110,0x22FFFFFF));
        }
        if(g.hurtT>0) r(o,0,0,W,H,0x44AA1111);
        if(g.sanity<30){ // галлюцинации
            sprite(o,ENEMY,120+((int)(g.time*30)%40),356,9,pal(0xFF2A2A33,0xFF888888),false);
            sprite(o,ENEMY,W-190,356,9,pal(0xFF2A2A33,0xFF888888),true);
        }
        hud(g,o);
    }

    static void bar(List<DrawCmd> o,float x,float y,float w,float frac,int c,String label){
        r(o,x,y,w,22,0xFF222833); r(o,x,y,w*Math.max(0,Math.min(1,frac)),22,c);
        t(o,label,x+8,y+17,17,TEXT);
    }
    static void hud(Game g,List<DrawCmd> o){
        r(o,0,0,W,90,0xE60B0D12);
        t(o,"ВАГОН "+g.wagon+"/"+Game.WAGONS+(g.comp>=0?" · КУПЕ "+(g.comp+1):" · КОРИДОР")+" → ЛОКОМОТИВ",24,34,25,TEXT);
        bar(o,24,48,190,g.hp/100f,RED,"❤ "+(int)g.hp);
        bar(o,224,48,190,g.sanity/100f,0xFF9B7BD4,"🧠 "+(int)g.sanity);
        bar(o,424,48,190,g.battery/100f,GOLD,"🔦 "+(int)g.battery);
        bar(o,624,48,190,g.stamina/100f,GREEN,"💨 "+(int)g.stamina);
        t(o,"ключей "+g.keys+" · ✦ "+g.memories+"/5 · "+(g.weapon.isEmpty()?"кулаки":g.weapon+" ×"+g.weaponDur),24,86,19,DIM);
        int md=g.monsterDistance();
        String warn=md==0?"⚠ ОН В ЭТОМ ВАГОНЕ":md==1?"Шаги за стеной…":"Монстр: "+md+" ваг.";
        tc(o,warn,640,34,23,md<=1?RED:DIM);
        if(g.bannerT>0){ r(o,140,96,1000,54,0xE62A2118); tc(o,g.banner,640,132,24,GOLD); }
        if(g.msgT>0){ r(o,90,600,760,50,0xE6141822); wrap(o,g.message,110,634,23,TEXT,58,28); }
        String hint=g.actionHint();
        if(!hint.isEmpty()&&g.bannerT<=0){ r(o,340,96,600,46,0xD6141822); tc(o,hint,640,128,24,GOLD); }
    }

    static void menu(Game g,List<DrawCmd> o){
        trainBackdrop(g,o,false);
        r(o,0,0,W,H,0xB30B0D12);
        tc(o,"ПОЕЗД",640,120,92,TEXT);
        tc(o,"ночной хоррор · 30 вагонов · дойди до локомотива",640,168,28,DIM);
        tc(o,"🎫 Обрывков билета: "+g.meta.tickets+"   Забегов: "+g.meta.runs+"   Побед: "+g.meta.wins+"   Смертей: "+g.meta.deaths,640,222,26,GOLD);
        // Журнал проводника: фрагменты правды и подсказки по сценариям.
        tc(o,"Журнал проводника — фрагменты правды:",640,252,21,DIM);
        StringBuilder j=new StringBuilder();
        for(int i=0;i<5;i++) j.append(Content.SCENARIOS[i].title).append(" ✦").append(g.meta.truth[i]).append("/5    ");
        tc(o,j.toString(),640,282,19,DIM);
        if(g.meta.lastDeathWagon>0)
            tc(o,"Поезд помнит: твой рюкзак ждёт в купе. Ты погиб у вагона "+g.meta.lastDeathWagon+".",640,312,21,0xFF9FD8C9);
        tc(o,"Прокачка — следствие воспоминаний. Глаголы открывают новые действия.",640,540,21,DIM);
    }
    static void intro(Game g,List<DrawCmd> o){
        trainBackdrop(g,o,true);
        r(o,0,0,W,H,0xC20B0D12);
        tc(o,g.sc().title,640,150,52,g.sc().accent);
        tc(o,g.sc().hero,640,196,28,DIM);
        wrap(o,g.sc().intro,240,270,30,TEXT,52,42);
        tc(o,"Старт: вагон "+g.startWagon+" из "+Game.WAGONS+". Чем ближе к локомотиву — тем страшнее.",640,470,27,GOLD);
        tc(o,"С собой: "+g.sc().startItem+(g.meta.chosenKeepsake>=0&&!Game.KEEPSAKE_NAMES[g.meta.chosenKeepsake].equals(g.sc().startItem)?" + "+Game.KEEPSAKE_NAMES[g.meta.chosenKeepsake]:""),640,512,25,DIM);
        if(g.meta.truth[g.scenario]>=1)
            tc(o,"Журнал: "+g.sc().enemyHints[Math.min(2,g.meta.truth[g.scenario]-1)],640,548,23,0xFF9FD8C9);
    }
    static void event(Game g,List<DrawCmd> o){
        r(o,0,0,W,H,0xA6000000);
        r(o,110,120,1060,320,0xFF161B26); r(o,110,120,1060,6,g.sc().accent);
        tc(o,g.currentEvent.title,640,196,44,g.sc().accent);
        wrap(o,g.currentEvent.text,190,268,30,TEXT,56,42);
    }
    static void end(Game g,List<DrawCmd> o){
        trainBackdrop(g,o,false);
        r(o,0,0,W,H,0xC20B0D12);
        tc(o,g.endTitle,640,170,58,g.won?GOLD:RED);
        wrap(o,g.endText,220,260,30,TEXT,54,42);
        tc(o,"🎫 Заработано обрывков билета: "+g.ticketsEarned+"   Всего: "+g.meta.tickets,640,500,28,GOLD);
        tc(o,"Журнал проводника обновлён. Поезд запомнил тебя.",640,540,24,DIM);
    }
}
