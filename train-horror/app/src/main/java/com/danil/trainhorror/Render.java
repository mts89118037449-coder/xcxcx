package com.danil.trainhorror;

import java.util.*;

// Отрисовка 1280x720. Правила после жалоб Danil с телефона:
// 1) Герой НИКОГДА не пропадает: рисуется поверх темноты, событий и панелей,
//    в прятках виден под полкой, на меню/финале тоже на экране.
// 2) Коридор — стена с четырьмя видимыми дверями купе с номерами, без окон.
// 3) В купе дверь выхода справа всегда видна и подписана.
// 4) Меню — три крупные кнопки, журнал одной маленькой иконкой.
// 5) Каждое действие видно: цифры урона, всплывающие тексты, анимации героя.
public class Render {
    public static final int W=1280,H=720;
    static final int TEXT=0xFFF2EDE4, DIM=0xFFCFC7B8, RED=0xFFFF6E64, GREEN=0xFF7BC47F,
        GOLD=0xFFE8B34B, PANEL=0xE60D1118, BTN=0xCC10141E;

    public static class Btn{ public String id,label; public float x,y,w,h; public boolean draw=true;
        Btn(String i,String l,float x,float y,float w,float h){id=i;label=l;this.x=x;this.y=y;this.w=w;this.h=h;}
        Btn zone(String i,float x,float y,float w,float h){id=i;label="";this.x=x;this.y=y;this.w=w;this.h=h;draw=false;return this;}
        public boolean hit(float px,float py){return px>=x&&px<=x+w&&py>=y&&py<=y+h;} }

    // Кнопки экрана: один источник правды для отрисовки и касаний.
    public static List<Btn> buttons(Game g){
        List<Btn> b=new ArrayList<>();
        if(g.state==Game.MENU){
            float y=330;
            if(g.hasActiveRun){ b.add(new Btn("continue","▶  ПРОДОЛЖИТЬ",440,y,400,84)); y+=104; }
            b.add(new Btn("start","НОВЫЙ ЗАБЕГ",440,y,400,84)); y+=104;
            b.add(new Btn("help","КАК ИГРАТЬ",440,y,400,84));
            b.add(new Btn("journal","✦",W-76,20,56,56)); // журнал: одна маленькая иконка
        } else if(g.state==Game.HELP||g.state==Game.JOURNAL){
            b.add(new Btn("back","← НАЗАД",40,628,240,64));
            if(g.state==Game.JOURNAL){
                if(g.trueEndingUnlocked()) b.add(new Btn("wagon0","ВАГОН 0 — ИСТИННЫЙ ФИНАЛ",340,548,600,60));
                b.add(new Btn("keepsake","Памятная вещь: "+(g.meta.chosenKeepsake<0?"нет":Game.KEEPSAKE_NAMES[g.meta.chosenKeepsake]),340,472,600,60));
                String[] un={"Фонарь дольше","Тихие шаги","Рюкзак","Крепкие нервы"}; for(int i=0;i<4;i++) b.add(new Btn("up"+i,un[i]+" ур."+g.meta.upgrades[i]+" · "+(5+g.meta.upgrades[i]*5),60+i*305,300,285,64));
                String[] vn={"Слушать","Запирать","Дыхание","Мел","Баррикада"}; for(int i=0;i<5;i++) b.add(new Btn("verb"+i,(g.meta.verbs[i]?"✓ ":"")+vn[i]+" · "+Game.VERB_COST[i],40+i*248,384,232,64));
            }
        } else if(g.state==Game.INTRO){
            b.add(new Btn("go","ВОЙТИ В ПОЕЗД",440,560,400,84));
        } else if(g.state==Game.EVENT){
            b.add(new Btn("ev0",g.currentEvent.a,300,470,900,72));
            b.add(new Btn("ev1",g.currentEvent.b,300,556,900,72));
            if(g.endingChoice) b.add(new Btn("ev2","Остаться в поезде навсегда",300,642,900,64));
        } else if(g.state==Game.END){
            b.add(new Btn("menu","В МЕНЮ",440,560,400,84));
        } else if(g.state==Game.PLAY){
            // Без больших кнопок и без свайпов: бока экрана — движение нажатием,
            // двери/предметы/враги нажимаются сами, в углу маленькие иконки.
            b.add(new Btn("","",0,0,0,0).zone("left",0,86,430,H-86));
            b.add(new Btn("","",0,0,0,0).zone("right",850,86,430,H-86));
            b.add(new Btn("","",0,0,0,0).zone("center",430,86,420,H-86));
            b.add(new Btn("pause","Меню",10,96,120,56));
            b.add(new Btn("flash",g.flashlight?"Фонарь вкл":"Фонарь",10,648,170,60));
            b.add(new Btn("journal","Журнал",190,648,150,60));
            b.add(new Btn("food","Есть ♥"+g.food,350,648,160,60));
            b.add(new Btn("med","Лечиться ✚"+g.med,520,648,190,60));
            if(g.gun&&g.ammo>0) b.add(new Btn("shoot","Стрелять "+g.ammo,720,648,190,60));
            if(g.meta.verbs[0]) b.add(new Btn("listen","Слушать",10,162,150,56));
            if(g.enemyHere()&&!g.smoking){
                b.add(new Btn("attackbtn","👊 УДАРИТЬ",W-270,596,250,92));
                b.add(new Btn("blockbtn","🛡 Блок",W-450,620,165,68));
                b.add(new Btn("dodgebtn","↩ Уклонение",W-640,620,175,68));
            }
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
    // Спрайт ногами на floorY, центр cx. Центр всегда внутри экрана: никто не уезжает за край.
    static void actor(List<DrawCmd> o,String name,float cx,float floorY,float h,float ratio,boolean flip,int alpha){
        float w=h*ratio;
        cx=Math.max(w/2+4,Math.min(W-w/2-4,cx));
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
    // Крупная читаемая иконка действия с подписью: тап по ней/объекту — действие.
    static void icon(Game g,List<DrawCmd> o,String emoji,String label,float x,float y){
        float bob=(float)Math.sin(g.time*3.2f+x*0.01f)*3;
        o.add(DrawCmd.circle(x,y+bob,36,0xE610141E));
        o.add(DrawCmd.line(x-36,y+bob,x+36,y+bob,0xE6C8A05A,2));
        drawPictogram(o,label==null?"":label,x,y+bob);
        if(label!=null&&!label.isEmpty()){
            float lx=Math.max(92,Math.min(W-92,x));
            r(o,lx-88,y+bob+40,176,36,0xE610141E);
            tc(o,label,lx,y+bob+66,23,GOLD);
        }
    }
    // Пиктограмма рисует само действие: рука, дверь, книга, кулак, щит, аптечка, фонарь.
    static void drawPictogram(List<DrawCmd> o,String label,float x,float y){
        int c=TEXT, gold=GOLD;
        if(label.contains("ВОЙТИ")||label.contains("ВЫЙТИ")||label.contains("вагон")||label.contains("ЗАКРЫТО")||label.contains("ЛОКОМОТИВ")){
            r(o,x-13,y-20,26,40,0xFF46301F); o.add(DrawCmd.line(x-13,y-20,x+13,y-20,gold,3));
            o.add(DrawCmd.line(x-13,y+20,x+13,y+20,gold,3)); o.add(DrawCmd.circle(x+7,y,3,gold));
            o.add(DrawCmd.line(x+16,y,x+26,y,gold,4));
        } else if(label.contains("СПРЯТАТЬСЯ")){
            r(o,x-22,y+8,44,8,c); o.add(DrawCmd.circle(x-8,y-2,7,c)); o.add(DrawCmd.circle(x+8,y-2,7,c));
            o.add(DrawCmd.line(x-22,y-16,x+22,y+16,RED,4));
        } else if(label.contains("ЗАПИСКА")||label.contains("ЗАГАДКА")){
            r(o,x-16,y-18,32,36,0xFFF2EDE4); o.add(DrawCmd.line(x,y-18,x,y+18,0xFF8A7A5A,3));
            o.add(DrawCmd.line(x-11,y-8,x-3,y-8,0xFF333333,3)); o.add(DrawCmd.line(x+3,y+2,x+11,y+2,0xFF333333,3));
        } else if(label.contains("БИТЬ")){
            o.add(DrawCmd.circle(x,y-4,15,c));
            for(int i=-1;i<=1;i++) o.add(DrawCmd.line(x+i*9,y-16,x+i*9,y-24,c,5));
            r(o,x-10,y+8,20,14,c);
        } else if(label.contains("ОБЫСКАТЬ")||label.contains("ПРОВЕРИТЬ")||label.contains("ключ")||label.contains("оружие")||label.contains("еда")||label.contains("лекарство")||label.contains("батарейки")||label.contains("фрагмент")||label.contains("рюкзак")||label.contains("пистолет")||label.contains("патроны")){
            // Рука, которая подбирает предмет.
            o.add(DrawCmd.line(x-18,y+16,x-2,y-2,c,7));
            o.add(DrawCmd.line(x-2,y-2,x+12,y-12,c,6));
            o.add(DrawCmd.line(x-2,y-2,x+16,y-4,c,6));
            o.add(DrawCmd.line(x-2,y-2,x+12,y+6,c,6));
            o.add(DrawCmd.circle(x+14,y+14,7,gold));
        } else if(label.contains("ПОМОЧЬ")){
            tc(o,"♥",x,y+14,36,RED);
        } else if(label.contains("ПОГОВОРИТЬ")){
            r(o,x-20,y-16,40,26,0xFFF2EDE4); o.add(DrawCmd.line(x-8,y+10,x-14,y+22,0xFFF2EDE4,5));
            tc(o,"…",x,y+4,28,0xFF222222);
        } else if(label.contains("АНОМАЛИЯ")){
            tc(o,"✦",x,y+14,38,gold);
        } else {
            tc(o,"↪",x,y+12,32,c);
        }
    }
    // Красивый фонарь: клетка, тёплое стекло, ручка. Качается при ходьбе и развороте.
    static void lantern(List<DrawCmd> o,float x,float y,float sway,boolean lit){
        float lx=x+sway;
        o.add(DrawCmd.line(x,y-34,lx,y-16,0xFF8A7A5A,3));       // ручка-дуга
        r(o,lx-11,y-16,22,6,0xFF3A2E22);                        // крышка
        r(o,lx-13,y-10,26,30,0xFF241A12);                       // клетка
        if(lit){ glow(o,lx,y+5,34,0xFFBE5A,90); r(o,lx-7,y-6,14,22,0xFFFFD98A); r(o,lx-3,y-2,6,14,0xFFFFF2D2); }
        else r(o,lx-7,y-6,14,22,0xFF4A4238);
        o.add(DrawCmd.line(lx-13,y-10,lx-13,y+20,0xFF8A7A5A,3));
        o.add(DrawCmd.line(lx+13,y-10,lx+13,y+20,0xFF8A7A5A,3));
        r(o,lx-11,y+20,22,5,0xFF3A2E22);                        // дно
    }
    static void dust(Game g,List<DrawCmd> o){
        Random rr=new Random(7);
        for(int i=0;i<90;i++){
            float x=(rr.nextInt(W)+(int)(g.time*9))%W, y=90+rr.nextInt(550);
            r(o,x,y,2,2,0x50FFEED2);
        }
    }

    static final int[] ENEMY_SPRITE={2,3,1,0,4};
    static final float[] ENEMY_RATIO={161f/256,169f/268,86f/196,156f/248,119f/252};

    public static List<DrawCmd> frame(Game g){
        List<DrawCmd> o=new ArrayList<>();
        float shakeX=g.shakeT>0?(float)Math.sin(g.time*90)*7*(g.shakeT/0.22f):0;
        float shakeY=g.shakeT>0?(float)Math.cos(g.time*110)*4*(g.shakeT/0.22f):0;
        switch(g.state){
            case Game.MENU: menu(g,o); break;
            case Game.HELP: help(g,o); break;
            case Game.JOURNAL: journal(g,o); break;
            case Game.INTRO: intro(g,o); break;
            case Game.END: end(g,o); break;
            default: play(g,o); if(g.state==Game.EVENT) event(g,o); break;
        }
        // Переход между локациями: короткое затухание, видно, что экран сменился.
        if(g.transitionT>0&&g.state==Game.PLAY){
            int a=(int)(170*Math.min(1f,g.transitionT/0.45f));
            r(o,0,0,W,H,(a<<24));
        }
        if(shakeX!=0||shakeY!=0) for(DrawCmd d:o){ d.x+=shakeX; d.y+=shakeY; if(d.pts!=null)for(int i=0;i<d.pts.length;i++)d.pts[i]+=i%2==0?shakeX:shakeY; }
        for(Btn b:buttons(g)){ if(!b.draw)continue;
            r(o,b.x,b.y,b.w,b.h,BTN);
            o.add(DrawCmd.line(b.x,b.y,b.x+b.w,b.y,0xE6C8A05A,2));
            o.add(DrawCmd.line(b.x,b.y+b.h,b.x+b.w,b.y+b.h,0xE6C8A05A,2));
            o.add(DrawCmd.line(b.x,b.y,b.x,b.y+b.h,0xE6C8A05A,2));
            o.add(DrawCmd.line(b.x+b.w,b.y,b.x+b.w,b.y+b.h,0xE6C8A05A,2));
            int size=b.w<=60?22:(b.label.length()>26?18:(b.w<240?19:26));
            tc(o,b.label,b.x+b.w/2,b.y+b.h/2+size/3,size,TEXT);
        }
        return o;
    }

    // ---------- Коридор: стена с дверями купе, никаких окон ----------
    static void corridor(Game g,List<DrawCmd> o,Game.Wagon w){
        // Стена: тёмное дерево, панели, потолок с лампами, пол с ковровой дорожкой.
        r(o,0,86,W,470,0xFF2A1D16);
        for(int x=0;x<W;x+=64){ r(o,x,86,3,470,0xFF1D130E); r(o,x+30,86,1,470,0xFF3A281C); }
        r(o,0,86,W,44,0xFF17100C);
        for(int i=0;i<3;i++){ float lx=375+i*265;
            o.add(DrawCmd.circle(lx,146,34,0x26FFBE5A));
            o.add(DrawCmd.circle(lx,146,10,0xFFFFD98A));
            r(o,lx-2,130,4,8,0xFF0D0A08);
        }
        r(o,0,556,W,164,0xFF1C1410);                       // пол
        for(int x=0;x<W;x+=90) o.add(DrawCmd.line(x,556,x-40,H,0xFF2E2018,3));
        r(o,0,612,W,58,0xFF4A1620);                        // ковровая дорожка
        r(o,0,612,W,5,0xFFC8A05A); r(o,0,665,W,5,0xFFC8A05A);
        // Двери купе: каждая видна, с номером, ручкой и светом в щели.
        for(int i=0;i<4;i++){
            float cx=sx(Game.DOOR_X[i]); float dw=196, dx=cx-dw/2, dy=196, dh=364;
            boolean near=Math.abs(g.px-Game.DOOR_X[i])<110;
            if(near) glow(o,cx,dy+dh/2,190,0xFFBE5A,60);
            r(o,dx-12,dy-14,dw+24,dh+14,0xFF120C09);       // наличник
            r(o,dx,dy,dw,dh,near?0xFF5A3A22:0xFF46301F);   // дверь
            r(o,dx+18,dy+64,dw-36,150,0xFF38261A);         // верхняя филёнка
            r(o,dx+18,dy+238,dw-36,120,0xFF38261A);        // нижняя филёнка
            r(o,dx+30,dy+76,dw-60,126,0xFF241A12);
            r(o,dx+30,dy+250,dw-60,96,0xFF241A12);
            // Матовое стекло с тёплым светом из купе.
            r(o,dx+58,dy+88,dw-116,86,near?0xFFFFC978:0xFFB98A4E);
            r(o,dx+58,dy+88,dw-116,86,0x33FFFFFF);
            o.add(DrawCmd.line(cx,dy+88,cx,dy+174,0xFF46301F,5));
            // Номер купе на латунной табличке.
            r(o,cx-72,dy+8,144,40,0xFFC8A05A);
            tc(o,"КУПЕ "+(i+1),cx,dy+37,26,0xFF1D130E);
            // Ручка и замочная скважина.
            o.add(DrawCmd.circle(dx+dw-34,dy+226,11,0xFFE8B34B));
            r(o,dx+dw-46,dy+220,26,9,0xFFC8A05A);
            o.add(DrawCmd.circle(dx+dw-34,dy+252,5,0xFF120C09));
            // Табличка купе: у каждой двери своя.
            if(w!=null){ r(o,cx-66,dy+186,132,28,0xD8141822);
                tc(o,Content.COMP_SIGNS[w.sign[i]],cx,dy+206,17,DIM); }
            // Следы и повреждения двери.
            if(w!=null) for(int k=0;k<w.doorDamage[i];k++){
                float sxp=dx+24+k*44, syp=dy+268+k*22;
                o.add(DrawCmd.line(sxp,syp,sxp+30,syp+16,0xFF1D130E,3));
                o.add(DrawCmd.line(sxp+6,syp+4,sxp+34,syp+20,0xFF6E4A2E,2));
            }
            // Свет в щели под дверью: цвет зависит от купе.
            int[] doorGlow={0xFFFFD98A,0xFF9FD8C9,0xFFFF8A6E,0xFFB7C9FF};
            r(o,dx+6,dy+dh-4,dw-12,4,w!=null?doorGlow[(w.decor[i])%4]:0xFFFFD98A);
            if(near){
                o.add(DrawCmd.line(dx-12,dy-14,dx+dw+12,dy-14,0xFFFFD94D,4));
                o.add(DrawCmd.line(dx-12,dy+dh,dx+dw+12,dy+dh,0xFFFFD94D,4));
                o.add(DrawCmd.line(dx-12,dy-14,dx-12,dy+dh,0xFFFFD94D,4));
                o.add(DrawCmd.line(dx+dw+12,dy-14,dx+dw+12,dy+dh,0xFFFFD94D,4));
            }
            if(w!=null&&w.chalk[i]) tc(o,"✕ был здесь",cx,dy+dh+30,20,0xFFFFFFFF);
            boolean enemyInside=false;
            if(w!=null) for(Game.Enemy e:w.enemies) if(!e.dead&&e.loc==i) enemyInside=true;
            if(enemyInside){ r(o,cx-86,dy+222,172,30,0xD85A1414); tc(o,"⚠ внутри кто-то есть",cx,dy+243,17,0xFFFFB0A0); }
            if(near) icon(g,o,"↪","ВОЙТИ",cx,dy+92);
        }
        // Торцевые двери переходов между вагонами.
        boolean locked=w!=null&&w.locked&&!w.unlocked;
        endDoor(g,o,52,"←","вагон "+Math.min(Game.WAGONS,g.wagon+1),false);
        endDoor(g,o,W-52,"→",g.wagon==1?"ЛОКОМОТИВ":locked?"ЗАКРЫТО ⚿":"вагон "+(g.wagon-1),locked);
        if(w!=null&&w.shortcut){ tc(o,"СЛУЖ. ПЕРЕХОД",640,128,20,GOLD); icon(g,o,"⇪","сокращалка",640,205); }
    }
    static void endDoor(Game g,List<DrawCmd> o,float cx,String arrow,String label,boolean locked){
        r(o,cx-34,190,68,370,0xFF120C09);
        r(o,cx-26,202,52,358,locked?0xFF3A2020:0xFF2E3A34);
        r(o,cx-16,226,32,120,0xFF8AA6B8);
        icon(g,o,arrow,label,cx,300);
    }

    // ---------- Купе: фон + очевидная дверь выхода справа ----------
    static void compartment(Game g,List<DrawCmd> o){
        img(o,"bg_compartment",0,0,W,H,false,255);
        r(o,0,0,W,H,0x30000A14);
        // Дверь выхода: нарисована поверх фона справа, подписана, всегда видна.
        float dx=1046,dy=150,dw=196,dh=430;
        boolean near=g.px>Game.EXIT_X-160;
        if(near) glow(o,dx+dw/2,dy+dh/2,200,0xFFBE5A,70);
        r(o,dx-12,dy-14,dw+24,dh+14,0xFF120C09);
        r(o,dx,dy,dw,dh,near?0xFF5A3A22:0xFF46301F);
        r(o,dx+18,dy+70,dw-36,150,0xFF38261A);
        r(o,dx+18,dy+248,dw-36,130,0xFF38261A);
        r(o,dx+52,dy+92,dw-104,104,0xFFFFC978);
        o.add(DrawCmd.line(dx+dw/2,dy+92,dx+dw/2,dy+196,0xFF46301F,5));
        r(o,dx+8,dy+8,dw-16,46,0xFF1E5A34);
        tc(o,"ВЫХОД →",dx+dw/2,dy+41,27,0xFFFFFFFF);
        o.add(DrawCmd.circle(dx+34,dy+238,11,0xFFE8B34B));
        r(o,dx+22,dy+232,26,9,0xFFC8A05A);
        r(o,dx+6,dy+dh-4,dw-12,4,0xFFFFD98A);
        tc(o,"в коридор",dx+dw/2,dy+dh+32,21,GOLD);
        if(near) icon(g,o,"↪","ВЫЙТИ",dx+dw/2,dy+330);
        Game.Wagon w=g.cur();
        if(w!=null&&g.comp>=0){
            // Уникальная обстановка и пассажир этого купе.
            r(o,330,150,620,64,0xD8141822);
            tc(o,Content.COMP_DECOR[w.decor[g.comp]],640,178,21,TEXT);
            tc(o,Content.COMP_PASSENGER[w.passenger[g.comp]],640,204,20,DIM);
            int si=ENEMY_SPRITE[g.scenario];
            actor(o,"enemy"+si+"_0",790,652,205,ENEMY_RATIO[si],true,115);
        }
        if(!g.hidden){
            icon(g,o,"☾","СПРЯТАТЬСЯ",140,455);
            String act=g.compActionLabel();
            if(!act.isEmpty()){
                String em=act.equals("ОБЫСКАТЬ")?"⌕":act.equals("ПОГОВОРИТЬ")?"💬":
                    act.equals("ЗАГАДКА")?"?":act.equals("ПОМОЧЬ")?"♥":
                    act.equals("ПРОВЕРИТЬ")?"⚠":"✦";
                icon(g,o,em,act,640,268);
            } else icon(g,o,"✎","ЗАПИСКА",640,360);
        }
    }

    // Герой с процедурными анимациями поверх спрайта. Никогда не пропадает.
    static void hero(Game g,List<DrawCmd> o,float hx,float floor){
        float bob=0, squash=1f, lean=0, alpha=255;
        String iconTop=null;
        if(g.moving&&!g.hidden) bob=Math.abs((float)Math.sin(g.walkT*Math.PI*2))*3; // ноги почти на полу
        else bob=(float)Math.sin(g.time*2.2f)*2.5f; // дыхание на месте
        if(g.animT>0){
            float p=1f-g.animT/g.animDur, curve=(float)Math.sin(p*Math.PI);
            switch(g.anim){
                case "pickup": squash=1f-0.22f*curve; lean=g.facing*16*curve; iconTop="✦"; break;
                case "door": lean=g.facing*12*curve; alpha=255-(int)(90*curve); break;
                case "hide": case "unhide": squash=1f-0.45f*curve; break;
                case "eat": lean=g.facing*8*curve; iconTop="♥"; break;
                case "med": lean=-g.facing*6*curve; iconTop="✚"; break;
                case "note": lean=g.facing*10*curve; iconTop="✎"; break;
                case "block": squash=1f-0.10f*curve; lean=-g.facing*10*curve; break;
                case "dodge": squash=1f-0.28f*curve; lean=g.facing*26*curve; break;
                case "hurt": lean=-g.facing*20*curve; squash=1f-0.08f*curve; break;
                case "death": squash=1f-0.55f*p; alpha=255-(int)(70*p); break;
                case "no": lean=(float)Math.sin(p*Math.PI*4)*7; break;      // качает головой: нельзя
                case "smoke": squash=1f-0.18f*curve; iconTop="~"; break;   // сидит и курит
                case "turn": break;
            }
        }
        if(g.hidden){
            // Под нижней полкой: герой виден — голова, шарф и глаза в проёме.
            float ex=270;
            glow(o,ex,580,110,0xFFE9B0,55);
            r(o,ex-130,528,260,120,0xFF120C09);
            actor(o,"hero0",ex,652,205,171f/240,g.facing<0,255);
            r(o,ex-130,612,260,40,0xE61A120C); // край полки закрывает только ноги
            tc(o,"ты под полкой — дыши тихо",ex,508,23,GOLD);
            return;
        }
        int fr;
        float lunge=0;
        if(g.attackT>0){ // замах назад, затем удар вперёд: фазы видны
            float p=1f-g.attackT/0.38f;
            fr=p<0.35f?1:2;
            lunge=g.facing*(p<0.35f?-18*(p/0.35f):44*(float)Math.sin((p-0.35f)/0.65f*Math.PI));
        } else fr=g.moving?((int)(g.walkT*8))%4:0;
        float h=312*squash;
        float turnScale=g.turnT>0?Math.abs((float)Math.cos((1f-g.turnT/0.24f)*Math.PI)):1f;
        glow(o,hx+lean,floor-160,120,0xFFE9B0,42); // тёплый контур: герой читается в темноте
        actor(o,"hero"+fr,hx+lean+lunge,floor-bob,h,(171f/240)*(0.35f+0.65f*turnScale),g.facing<0,(int)alpha);
        // Фонарь в руке героя, качается при ходьбе и развороте.
        float sway=(g.moving?(float)Math.sin(g.walkT*Math.PI*2)*9:0)+(g.turnT>0?g.facing*14*(g.turnT/0.24f):0);
        lantern(o,hx+lean+lunge+g.facing*58,floor-150-bob,sway,g.flashlight&&g.battery>0);
        if(g.attackT>0){ // дуга удара
            float p=1f-g.attackT/0.38f;
            if(p>0.3f){
                float ax=hx+g.facing*52, ay=floor-190;
                o.add(DrawCmd.line(ax,ay-70,ax+g.facing*105,ay+38,0xFFFFF2D2,8));
                o.add(DrawCmd.line(ax,ay-40,ax+g.facing*95,ay+58,0xB3FFD94D,5));
            }
        }
        if(g.blockT>0){ // щит блока перед героем
            float bx=hx+g.facing*78;
            o.add(DrawCmd.line(bx,floor-270,bx,floor-60,0xFF9FD8C9,7));
            tc(o,"БЛОК",bx,floor-292,20,0xFF9FD8C9);
        }
        if(iconTop!=null) tc(o,iconTop,hx+lean,floor-h-34-bob,34,GOLD);
        if(g.muzzleT>0) glow(o,hx+g.facing*105,floor-165,52,0xFFD94D,160);
    }

    static void play(Game g,List<DrawCmd> o){
        boolean comp=g.comp>=0;
        float floor=comp?660:648;
        Game.Wagon w=g.cur();
        if(g.smoking) smokingRoom(g,o);
        else if(comp) compartment(g,o); else corridor(g,o,w);
        // Находки: тёплое свечение, крупная иконка и подпись.
        if(w!=null) for(Game.Loot l:w.loot){
            if(l.taken||l.comp!=g.comp)continue;
            float x=sx(l.x);
            float bob=(float)Math.sin(g.time*4+l.x)*4;
            glow(o,x,512+bob,48,0xFFC878,65);
            String em=l.kind.equals("memory")?"✦":l.kind.equals("key")?"⚿":
                l.kind.equals("backpack")?"▣":l.kind.equals("food")?"♥":
                l.kind.equals("med")?"✚":l.kind.equals("battery")?"⚡":
                l.kind.equals("gun")?"✹":l.kind.equals("ammo")?"••":"⚒";
            icon(g,o,em,g.lootName(l.kind),x,462+bob);
        }
        // Темнота без фонаря — ДО актёров: герой и враги поверх, никто не пропадает.
        if(!(g.flashlight&&g.battery>0)) r(o,0,86,W,H-86,0x59000000);
        // Враги — отражения вины текущей истории.
        if(w!=null) for(Game.Enemy e:w.enemies){
            if(e.dead||e.loc!=g.comp)continue;
            float x=sx(e.x);
            int si=ENEMY_SPRITE[g.scenario];
            int fr=((int)(g.time*3+e.x))%2;
            float h=g.scenario==2?250:305;
            float stagger=e.staggerT>0?(e.x>g.px?16:-16)*(e.staggerT/0.32f):0;
            float bob=Math.abs((float)Math.sin(g.time*5+e.x))*5;
            if(e.flashT>0){ o.add(DrawCmd.circle(x+stagger,floor-h/2,96,0x4DFF4030)); o.add(DrawCmd.circle(x+stagger,floor-h/2,58,0x66FFD94D)); } // вспышка попадания
            if(e.windup>0.12f) o.add(DrawCmd.circle(x,floor-h/2,110,0x33FF6E64));       // замах врага виден
            actor(o,"enemy"+si+"_"+fr,x+stagger,floor-bob,h,ENEMY_RATIO[si],e.x>g.px,255);
            r(o,x-58,floor-h-30,116,12,0xE63A3A3A);
            r(o,x-58,floor-h-30,116*Math.max(0,e.hp/e.maxHp),12,0xFFE05252);
            tc(o,(int)Math.ceil(Math.max(0,e.hp))+"",x,floor-h-40,19,TEXT);
            icon(g,o,"⚔","БИТЬ",x,floor-h-86);
            if(e.windup>0.12f) tc(o,"!",x+52,floor-h-44,52,RED);
        }
        // Он. Силуэт Смерти/перевозчика: тьма, фонарь, ключи. Имени игра не объясняет.
        if(g.mWagon==g.wagon&&g.mLoc==g.comp){
            float x=sx(g.mX);
            int fr=((int)(g.time*2.2f))%4;
            float h=392, wid=h*220f/292;
            boolean flip=g.mX>g.px;
            glow(o,x,floor-h/2,165,0x0A1428,90);
            actor(o,"conductor"+fr,x,floor,h,220f/292,flip,255);
            float sway=(float)Math.sin(g.time*1.7f)*7;
            float lx=x+(flip?-wid*0.42f:wid*0.42f)+sway, ly=floor-h*0.52f;
            glow(o,lx,ly,92,0xFFBE5A,85);
            tc(o,"ОН · билет не пробит",Math.max(190,Math.min(W-330,x)),floor-h-20,23,RED);
        }
        // Герой поверх всего игрового мира.
        float hx=sx(g.displayPx);
        hero(g,o,hx,floor);
        // Конус фонаря поверх, но прозрачный: героя не закрывает.
        if(g.flashlight&&g.battery>0&&!g.hidden){
            float fx=hx+g.facing*58, fy=floor-145;
            // Тёплый мягкий свет: слои эллипсов, никакого грубого треугольника.
            for(int i=5;i>=1;i--)
                o.add(DrawCmd.ellipse(fx+g.facing*i*52,fy+6,i*78,i*46,((26-i*3)<<24)|0xFFDC96));
            glow(o,fx,fy,72,0xFFE9B0,80);
        }
        if(g.sanity<30){ // галлюцинации по краям, полупрозрачные
            int si=ENEMY_SPRITE[g.scenario];
            actor(o,"enemy"+si+"_0",120,floor,300,ENEMY_RATIO[si],false,80);
            actor(o,"enemy"+si+"_1",W-120,floor,300,ENEMY_RATIO[si],true,80);
        }
        dust(g,o);
        vignette(o,90);
        if(g.hurtT>0) r(o,0,0,W,H,0x3DAA1111);
        for(Game.Particle pt:g.particles)
            o.add(DrawCmd.circle(sx(pt.x),pt.y,4,((int)(255*Math.min(1f,pt.t/0.4f))<<24)|(pt.color&0xFFFFFF)));
        // Всплывающие цифры и тексты результата действий.
        for(Game.FloatText f:g.floats){
            int a=(int)(255*Math.min(1f,f.t/0.5f));
            int c=(a<<24)|(f.color&0xFFFFFF);
            tc(o,f.text,sx(f.x),f.y,34,c);
        }
        hud(g,o);
    }

    // Тамбур-курилка: сейф-зона, тёплый свет, морозное окно, пепельница.
    static void smokingRoom(Game g,List<DrawCmd> o){
        r(o,0,86,W,470,0xFF33241A);
        for(int x=0;x<W;x+=64) r(o,x,86,3,470,0xFF241810);
        glow(o,640,300,340,0xFFBE5A,60);
        // Окно с морозом.
        r(o,500,140,280,240,0xFF1A2A3A); r(o,500,140,280,240,0x33FFFFFF);
        o.add(DrawCmd.line(640,140,640,380,0xFF46301F,8));
        for(int i=0;i<26;i++){ float x=520+(i*47)%240, y=160+(i*61)%200; tc(o,"✳",x,y,20,0xB3FFFFFF); }
        tc(o,"КУРИЛКА",640,124,34,GOLD);
        // Лавка и пепельница.
        r(o,430,520,420,26,0xFF5A3A22); r(o,460,546,24,90,0xFF38261A); r(o,796,546,24,90,0xFF38261A);
        r(o,612,492,56,16,0xFF8A8A8A); tc(o,"пепельница",640,486,18,DIM);
        float smokeY=470-(g.time*22)%90;
        tc(o,"~ ~ ~",640,smokeY,26,0x99FFFFFF);
        r(o,0,556,W,164,0xFF1C1410); r(o,0,612,W,58,0xFF3A2A1A);
        // Двери с номерами вагонов.
        endDoor(g,o,120,"←","вагон "+g.wagon,false);
        endDoor(g,o,W-120,"→","вагон "+g.smokeNext,false);
        tc(o,"сейф-зона: здесь не тронут. Рассудок и силы восстанавливаются.",640,432,23,0xFF9FD8C9);
        icon(g,o,"~","ПЕРЕДОХНУТЬ",640,470);
    }
    static String objective(Game g){
        if(g.state!=Game.PLAY&&g.state!=Game.EVENT) return "";
        if(g.smoking) return "Курилка. Передохни. Дверь справа — вагон "+g.smokeNext+", слева — обратно в вагон "+g.wagon+".";
        if(g.hidden) return "Ты под полкой. Удержание — не дышать. Тап — вылезти.";
        if(g.enemyHere()) return "Враг! Тап по врагу — герой подойдёт и ударит. Тап от врага — уклонение.";
        if(g.mWagon==g.wagon&&g.mLoc==g.comp) return "ОН ЗДЕСЬ. Уходи в другой вагон или прячься в купе под полку!";
        if(g.comp>=0) return "Купе "+(g.comp+1)+". Осмотрись: тап по предмету — взять. Дверь ВЫХОД справа — в коридор.";
        Game.Wagon w=g.cur();
        if(w!=null&&w.locked&&!w.unlocked) return "Переход дальше закрыт. Ключ в одном из купе этого вагона — заходи в двери.";
        if(g.wagonsPassed==0) return "Нажимай справа/слева, чтобы идти. Тап по двери купе — войти. Цель — локомотив справа.";
        return "Вагон "+g.wagon+". Иди вправо к локомотиву. Тап по двери — войти в купе.";
    }

    static void bar(List<DrawCmd> o,float x,float y,float w,float frac,int c,String label){
        r(o,x,y,w,22,0xE6181C26); r(o,x,y,w*Math.max(0,Math.min(1,frac)),22,c);
        t(o,label,x+8,y+17,17,0xFFFFFFFF);
    }
    static void hud(Game g,List<DrawCmd> o){
        r(o,0,0,W,86,0xE605080C);
        o.add(DrawCmd.line(0,86,W,86,0xFFC8A05A,2));
        t(o,"ВАГОН "+g.wagon+"/"+Game.WAGONS+(g.comp>=0?" · КУПЕ "+(g.comp+1):" · КОРИДОР"),24,32,24,TEXT);
        bar(o,24,48,190,g.hp/100f,0xFFE05252,"ЗДОР. "+(int)g.hp);
        bar(o,224,48,190,g.sanity/100f,0xFF9B7BD4,"РАСС. "+(int)g.sanity);
        bar(o,424,48,190,g.battery/100f,GOLD,"ФОНАРЬ "+(int)g.battery);
        bar(o,624,48,190,g.stamina/100f,0xFF7BC47F,"ВЫНОС. "+(int)g.stamina);
        int md=g.monsterDistance();
        String warn=md==0?"ОН В ЭТОМ ВАГОНЕ!":md==1?"Фонарь качается за стеной…":"Он: "+md+" ваг.";
        tc(o,warn,1010,32,22,md<=1?RED:DIM);
        t(o,"ключей "+g.keys+" · ✦ "+g.memories+"/5 · "+(g.weapon.isEmpty()?"кулаки":g.weapon+" ×"+g.weaponDur),520,32,19,DIM);
        // Подсказка сверху: что делать сейчас.
        String obj=objective(g);
        if(!obj.isEmpty()&&g.state==Game.PLAY){
            r(o,190,92,900,42,0xD8141822);
            tc(o,obj,640,120,21,GOLD);
        }
        if(g.bannerT>0){ r(o,240,140,800,50,0xE62A2118); tc(o,g.banner,640,173,23,GOLD); }
        if(g.msgT>0){ r(o,190,592,900,46,0xE6141822); tc(o,g.message,640,622,22,TEXT); }
    }

    static void menu(Game g,List<DrawCmd> o){
        img(o,"bg_menu",0,0,W,H,false,255);
        r(o,0,0,W,H,0x59050A12);
        // Герой слева, Контролёр справа: оба на экране.
        glow(o,215,470,130,0xFFE9B0,60);
        actor(o,"hero0",215,668,350,171f/240,false,255);
        glow(o,1065,430,150,0xFFBE5A,90);
        actor(o,"conductor0",1065,668,430,220f/292,true,240);
        vignette(o,110);
        tc(o,"ВАГОН 0",640,132,96,TEXT);
        tc(o,"Он уже пробил твой билет. Дойди до локомотива.",640,186,27,DIM);
        tc(o,"журнал",W-150,52,19,DIM);
    }
    static void help(Game g,List<DrawCmd> o){
        img(o,"bg_menu",0,0,W,H,false,255);
        r(o,0,0,W,H,0xB3050A12);
        actor(o,"hero0",150,668,320,171f/240,false,255);
        vignette(o,100);
        tc(o,"КАК ИГРАТЬ",640,96,54,TEXT);
        String[] lines={
            "Цель: дойти через вагоны до локомотива (вагон 1).",
            "Нажал справа по экрану — герой идёт вправо. Слева — влево.",
            "В коридоре четыре двери купе. Тап по двери — войти.",
            "В купе дверь ВЫХОД справа — обратно в коридор.",
            "Тап по предмету — взять. Тап по врагу — герой подойдёт и ударит.",
            "Тап в сторону от врага — уклонение. Удержание — блок.",
            "Контролёра убить нельзя. Прячься в купе под полку,",
            "удержание под полкой — не дышать. Он может угадать.",
            "Закрытый переход: ключ в одном из купе того же вагона.",
            "Смерть — не конец: поезд запоминает тебя, журнал хранит прогресс."};
        float y=170;
        for(String s:lines){ t(o,s,300,y,27,TEXT); y+=44; }
    }
    static void journal(Game g,List<DrawCmd> o){
        img(o,"bg_menu",0,0,W,H,false,255);
        r(o,0,0,W,H,0xC7050A12);
        vignette(o,100);
        tc(o,"ЖУРНАЛ ПРОВОДНИКА",640,84,48,TEXT);
        tc(o,"Твой билет из пяти обрывков одной жизни",640,124,24,DIM);
        String[] shortNames={"Ветеран","Жена","Дочь","Машинист","Свой труп"};
        StringBuilder j=new StringBuilder();
        for(int i=0;i<5;i++) j.append(shortNames[i]).append(" ✦").append(g.meta.truth[i]).append("/5    ");
        tc(o,j.toString(),640,166,22,TEXT);
        tc(o,"Обрывков билета: "+g.meta.tickets+"   Забегов: "+g.meta.runs+"   Побед: "+g.meta.wins+"   Смертей: "+g.meta.deaths,640,208,25,GOLD);
        if(g.meta.lastDeathWagon>0)
            tc(o,"Поезд помнит: твой рюкзак ждёт в купе стартового вагона. Ты погиб у вагона "+g.meta.lastDeathWagon+".",640,246,21,0xFF9FD8C9);
        tc(o,"Прокачка и глаголы — за обрывки билета:",640,282,21,DIM);
    }
    static void intro(Game g,List<DrawCmd> o){
        img(o,"bg_compartment",0,0,W,H,false,255);
        r(o,0,0,W,H,0x8C050A12);
        glow(o,180,470,120,0xFFE9B0,55);
        actor(o,"hero0",180,660,330,171f/240,false,255);
        vignette(o,100);
        tc(o,g.sc().title,700,140,52,g.sc().accent);
        tc(o,g.sc().hero,700,188,27,DIM);
        wrap(o,g.sc().intro,380,244,28,TEXT,50,36);
        tc(o,"Старт: вагон "+g.startWagon+" из "+Game.WAGONS+". Цель — локомотив, вагон 1.",700,500,25,GOLD);
        tc(o,"С собой: "+g.sc().startItem+(g.meta.chosenKeepsake>=0&&!Game.KEEPSAKE_NAMES[g.meta.chosenKeepsake].equals(g.sc().startItem)?" + "+Game.KEEPSAKE_NAMES[g.meta.chosenKeepsake]:""),700,532,23,DIM);
    }
    static void event(Game g,List<DrawCmd> o){
        // Панель справа, герой виден слева поверх затемнения. Панель въезжает.
        r(o,0,0,W,H,0x59000000);
        float slide=g.eventT>0?(g.eventT/0.35f)*60:0;
        r(o,280+slide,110,920,330,PANEL); r(o,280+slide,110,920,6,g.sc().accent);
        tc(o,g.currentEvent.title,740+slide,190,44,g.sc().accent);
        wrap(o,g.currentEvent.text,360+slide,262,30,TEXT,50,42);
        glow(o,150,470,120,0xFFE9B0,60);
        actor(o,"hero0",150,668,340,171f/240,false,255);
    }
    static void end(Game g,List<DrawCmd> o){
        img(o,"bg_menu",0,0,W,H,false,255);
        r(o,0,0,W,H,0x9E050A12);
        // Герой на финале виден: победил — стоит, погиб — осел под взглядом Контролёра.
        if(g.won){ glow(o,215,470,130,0xFFE9B0,70); actor(o,"hero0",215,668,350,171f/240,false,255); }
        else {
            actor(o,"hero3",215,668,270,171f/240,false,240);
            glow(o,1065,430,150,0xFFBE5A,90);
            actor(o,"conductor1",1065,668,430,220f/292,true,240);
        }
        vignette(o,110);
        tc(o,g.endTitle,640,150,56,g.won?GOLD:RED);
        wrap(o,g.endText,300,240,29,TEXT,50,42);
        tc(o,"Заработано обрывков билета: "+g.ticketsEarned+"   Всего: "+g.meta.tickets,640,500,27,GOLD);
        tc(o,"Журнал обновлён. Он по-прежнему собирает твой билет.",640,538,23,DIM);
    }
}
