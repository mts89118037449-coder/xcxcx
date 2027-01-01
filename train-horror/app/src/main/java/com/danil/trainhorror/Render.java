package com.danil.trainhorror;

import java.util.*;

// Отрисовка 1280x720. Один список команд для телефона (Canvas) и превью (RenderDump/PIL).
// Соблюдает RULES.md (0–34):
// - Герой всегда виден, ноги всех персонажей строго на линии пола, тень под ногами.
// - Коридор: bg_corridor в [52..1228], 4 двери купе точно совпадают с Game.DOOR_X.
// - У каждого купе свой детализированный фон (bg_comp_kid/wedding/military/burnt + bg_compartment).
// - Курилка: bg_smoking, безопасная зона, слева больший номер вагона, справа меньший.
// - Локомотив и Вагон 0: bg_locomotive.
// - Интерфейс крупный (зрение −10), без единого пересечения кнопок и без хрупких эмодзи.
public class Render {
    public static final int W=1280, H=720;
    static final int TEXT=0xFFF2EDE4, DIM=0xFFCFC7B8, RED=0xFFFF6E64, GREEN=0xFF7BC47F,
        GOLD=0xFFE8B34B, AMBER=0xFFC8A05A, TEAL=0xFF9FD8C9, PANEL=0xE80D1118,
        BTN=0xDC10151F, BTN_HI=0xEE1E2634, BTN_DIS=0x9912151C, BTN_ACT=0xEE1A2B20, BTN_ATK=0xEE3B1717;

    // Точные пропорции очищенных спрайтов (из tools/fix_sprites.py).
    static final float HERO_RATIO = 136f/211f;
    static final float COND_RATIO = 162f/292f;
    static final int[] ENEMY_SPRITE = {2, 3, 1, 0, 4};
    static final float[] ENEMY_RATIO = {156f/256f, 176f/268f, 102f/196f, 164f/248f, 132f/252f};

    // Коридор: bg_corridor нарисован внутри [CORR_X0 .. CORR_X0+CORR_W].
    static final float CORR_X0 = 52f, CORR_W = 1176f;
    static final float FLOOR_CORR = 636f, FLOOR_COMP = 640f, FLOOR_SMOKE = 640f;

    // Убирает символы, которых нет в DroidSans.ttf (стрелки/галочки).
    static String safeText(String s) {
        if (s == null) return "";
        return s.replace("←", "<").replace("→", ">").replace("↔", "-")
                .replace("✓", "+").replace("✕", "x").replace("↑", "^");
    }

    public static class Btn {
        public String id, label;
        public float x, y, w, h;
        public boolean draw = true, disabled = false;
        public int style = 0; // 0=normal, 1=action/gold, 2=attack/red, 3=safe/green, 4=compact
        public Btn(String i, String l, float x, float y, float w, float h) {
            id = i; label = l; this.x = x; this.y = y; this.w = w; this.h = h;
        }
        public Btn style(int s) { this.style = s; return this; }
        public Btn disabled(boolean d) { this.disabled = d; return this; }
        public Btn zone(String i, float x, float y, float w, float h) {
            id = i; label = ""; this.x = x; this.y = y; this.w = w; this.h = h; draw = false; return this;
        }
        public boolean hit(float px, float py) { return px >= x && px <= x + w && py >= y && py <= y + h; }
    }

    static boolean hasActionBtn(Game g) {
        if (g.state != Game.PLAY || g.hidden) return false;
        String hint = g.actionHint();
        return !hint.isEmpty() && !hint.equals("Осмотреться");
    }

    // Видимые UI-кнопки: один источник правды для отрисовки и касаний, строго без пересечений.
    public static List<Btn> buttons(Game g) {
        List<Btn> b = new ArrayList<>();
        if (g.state == Game.MENU) {
            if (g.hasActiveRun) {
                b.add(new Btn("continue", "ПРОДОЛЖИТЬ", 440, 310, 400, 76).style(1));
                b.add(new Btn("start", "НОВЫЙ ЗАБЕГ", 440, 400, 400, 76));
                b.add(new Btn("help", "КАК ИГРАТЬ", 440, 490, 400, 76));
            } else {
                b.add(new Btn("start", "НОВЫЙ ЗАБЕГ", 440, 340, 400, 82).style(1));
                b.add(new Btn("help", "КАК ИГРАТЬ", 440, 440, 400, 82));
            }
            b.add(new Btn("journal", "ЖУРНАЛ", W - 216, 18, 128, 48).style(4));
            b.add(new Btn("mute", g.meta.muted ? "ТИХО" : "ЗВУК", W - 78, 18, 66, 48).style(4));
        } else if (g.state == Game.HELP) {
            b.add(new Btn("back", "< НАЗАД", 40, 628, 220, 64));
        } else if (g.state == Game.JOURNAL) {
            String[] un = {"Фонарь дольше", "Тихие шаги", "Рюкзак больше", "Крепкие нервы"};
            for (int i = 0; i < 4; i++) {
                int lv = g.meta.upgrades[i];
                int cost = 5 + lv * 5;
                String lbl = lv >= 3 ? un[i] + " · МАКС" : un[i] + " " + lv + "/3 · " + cost;
                b.add(new Btn("up" + i, lbl, 40 + i * 304, 292, 288, 64)
                    .style(lv >= 3 ? 3 : 0).disabled(lv < 3 && g.meta.tickets < cost));
            }
            String[] vn = {"Слушать", "Запирать", "Дыхание", "Мел", "Баррикада"};
            for (int i = 0; i < 5; i++) {
                boolean own = g.meta.verbs[i];
                int cost = Game.VERB_COST[i];
                String lbl = own ? vn[i] + " (открыто)" : vn[i] + " · " + cost;
                b.add(new Btn("verb" + i, lbl, 40 + i * 248, 372, 232, 64)
                    .style(own ? 3 : 0).disabled(!own && g.meta.tickets < cost));
            }
            String ks = g.meta.chosenKeepsake < 0 ? "Памятная вещь: не выбрана"
                : "Вещь: " + Game.KEEPSAKE_NAMES[g.meta.chosenKeepsake] + " (" + Game.KEEPSAKE_BONUS[g.meta.chosenKeepsake] + ")";
            boolean anyKs = false;
            for (boolean k : g.meta.keepsake) if (k) anyKs = true;
            b.add(new Btn("keepsake", ks, 200, 456, 880, 60).style(anyKs ? 1 : 0).disabled(!anyKs));
            if (g.trueEndingUnlocked())
                b.add(new Btn("wagon0", "ВАГОН 0 — ИСТИННЫЙ ФИНАЛ", 340, 534, 600, 60).style(1));
            b.add(new Btn("back", "< НАЗАД", 40, 628, 220, 64));
        } else if (g.state == Game.INTRO) {
            b.add(new Btn("go", "ВОЙТИ В ПОЕЗД", 440, 566, 400, 82).style(1));
        } else if (g.state == Game.EVENT) {
            b.add(new Btn("ev0", g.currentEvent.a, 290, 458, 930, 68).style(1));
            b.add(new Btn("ev1", g.currentEvent.b, 290, 538, 930, 68));
            if (g.endingChoice) {
                String lbl2 = g.trueEnding ? "Разорвать расписание" : "Остаться в поезде навсегда";
                b.add(new Btn("ev2", lbl2, 290, 618, 930, 62));
            }
        } else if (g.state == Game.END) {
            b.add(new Btn("menu", "В МЕНЮ", 440, 568, 400, 82).style(1));
        } else if (g.state == Game.PLAY) {
            // Верхняя правая кнопка звука.
            b.add(new Btn("mute", g.meta.muted ? "ТИХО" : "ЗВУК", 1208, 8, 60, 34).style(4));
            // Компактный верхний ряд служебных кнопок (y=90..126 — не перекрывает КУПЕ 1 и двери!).
            float ux = 14f;
            b.add(new Btn("pause", "Меню", ux, 90, 92, 36).style(4)); ux += 98f;
            if (g.meta.verbs[0]) { b.add(new Btn("listen", "Слушать", ux, 90, 102, 36).style(4)); ux += 108f; }
            if (g.comp >= 0 && !g.smoking && g.meta.verbs[1]) {
                b.add(new Btn("lock", g.doorLocked ? "Отпереть" : "Запереть", ux, 90, 108, 36).style(g.doorLocked ? 3 : 4));
                ux += 114f;
            }
            if (g.comp >= 0 && !g.smoking && g.meta.verbs[4]) {
                b.add(new Btn("barricade", g.barricaded ? "Стоит" : "Баррикада", ux, 90, 114, 36)
                    .style(g.barricaded ? 3 : 4).disabled(!g.barricaded && g.food <= 0 && g.weaponDur <= 0));
            }

            // Нижний левый блок (14..732, y=636..708).
            b.add(new Btn("flash", g.flashlight ? "Фонарь ВКЛ" : "Фонарь", 14, 636, 146, 72)
                .style(g.flashlight && g.battery > 0 ? 1 : 0).disabled(!g.flashlight && g.battery <= 0));
            b.add(new Btn("journal", "Журнал", 170, 636, 132, 72));
            b.add(new Btn("food", "Еда (" + g.food + ")", 312, 636, 126, 72).disabled(g.food <= 0));
            b.add(new Btn("med", "Леч. (" + g.med + ")", 448, 636, 130, 72).disabled(g.med <= 0));
            if (g.gun)
                b.add(new Btn("shoot", "Огонь (" + g.ammo + ")", 588, 636, 144, 72)
                    .style(g.ammo > 0 ? 2 : 0).disabled(g.ammo <= 0));

            // Нижний правый блок (752..1266 — без пересечений с левым!).
            if (g.hidden) {
                b.add(new Btn("breath", g.breathT > 0 ? "ТИШЕ..." : "НЕ ДЫШАТЬ", 752, 628, 248, 80)
                    .style(g.breathT > 0 ? 3 : 0));
                b.add(new Btn("unhide", "ВЫЛЕЗТИ", 1012, 628, 254, 80).style(1));
            } else if (g.enemyHere() && !g.smoking) {
                b.add(new Btn("dodgebtn", "УКЛОН.", 752, 636, 144, 72).disabled(g.stamina < 10));
                b.add(new Btn("blockbtn", "БЛОК", 906, 636, 132, 72).style(g.blockT > 0 ? 3 : 0));
                b.add(new Btn("attackbtn", "УДАРИТЬ", 1048, 616, 218, 92).style(2).disabled(g.stamina < 9));
                if (hasActionBtn(g))
                    b.add(new Btn("action", g.actionHint(), 752, 548, 514, 58).style(1));
            } else if (hasActionBtn(g)) {
                b.add(new Btn("action", g.actionHint(), 790, 626, 476, 82).style(1));
            }
        }
        return b;
    }

    // Невидимые зоны нажатий прямо на игровых объектах (двери, лут, враги, укрытие, курилка).
    public static List<Btn> worldButtons(Game g) {
        List<Btn> wb = new ArrayList<>();
        if (g.state != Game.PLAY || g.hidden) return wb;
        Game.Wagon w = g.cur();
        if (g.smoking) {
            wb.add(new Btn("", "", 0, 0, 0, 0).zone("smoke_left", 40, 180, 180, 440));
            wb.add(new Btn("", "", 0, 0, 0, 0).zone("smoke_right", 1060, 180, 180, 440));
            wb.add(new Btn("", "", 0, 0, 0, 0).zone("smoke_rest", 520, 220, 240, 220));
            return wb;
        }
        // Враги — наивысший приоритет тапа по миру.
        if (w != null) {
            float floor = g.comp >= 0 ? FLOOR_COMP : FLOOR_CORR;
            for (int i = 0; i < w.enemies.size(); i++) {
                Game.Enemy e = w.enemies.get(i);
                if (e.dead || e.loc != g.comp) continue;
                float ex = sx(e.x);
                float h = g.scenario == 2 ? 250 : 305;
                wb.add(new Btn("", "", 0, 0, 0, 0).zone("enemy" + i, ex - 78, floor - h - 95, 156, h + 100));
            }
        }
        if (g.comp >= 0) {
            // Лут.
            if (w != null) for (int i = 0; i < w.loot.size(); i++) {
                Game.Loot l = w.loot.get(i);
                if (l.taken || l.comp != g.comp) continue;
                float lx = sx(l.x);
                wb.add(new Btn("", "", 0, 0, 0, 0).zone("loot" + i, lx - 58, 415, 116, 150));
            }
            // Выход справа, прятки слева под полкой, действие купе/записка в центре.
            wb.add(new Btn("", "", 0, 0, 0, 0).zone("comp_exit", 1020, 155, 225, 440));
            wb.add(new Btn("", "", 0, 0, 0, 0).zone("hide_icon", 50, 390, 200, 200));
            if (!g.compActionLabel().isEmpty())
                wb.add(new Btn("", "", 0, 0, 0, 0).zone("comp_action", 560, 240, 160, 155));
            else
                wb.add(new Btn("", "", 0, 0, 0, 0).zone("note_icon", 560, 300, 160, 150));
        } else {
            // Коридор: двери купе 1..4, переходы по бокам, служебный переход.
            for (int i = 0; i < 4; i++) {
                float cx = sx(Game.DOOR_X[i]);
                wb.add(new Btn("", "", 0, 0, 0, 0).zone("door" + i, cx - 64, 175, 128, 410));
            }
            wb.add(new Btn("", "", 0, 0, 0, 0).zone("exit_left", 0, 170, 82, 430));
            wb.add(new Btn("", "", 0, 0, 0, 0).zone("exit_right", 1198, 170, 82, 430));
            if (w != null && w.shortcut)
                wb.add(new Btn("", "", 0, 0, 0, 0).zone("shortcut", sx(Game.SHORTCUT_X) - 60, 220, 120, 280));
        }
        return wb;
    }

    // ---------- Примитивы ----------
    static void r(List<DrawCmd> o, float x, float y, float w, float h, int c) { o.add(DrawCmd.rect(x, y, w, h, c)); }
    static void rr(List<DrawCmd> o, float x, float y, float w, float h, float rad, int c) { o.add(DrawCmd.roundRect(x, y, w, h, rad, c)); }
    static void rrs(List<DrawCmd> o, float x, float y, float w, float h, float rad, int c, int sw) { o.add(DrawCmd.roundRectStroke(x, y, w, h, rad, c, sw)); }
    static void t(List<DrawCmd> o, String s, float x, float y, int size, int c) { o.add(DrawCmd.text(safeText(s), x, y, size, c, false, false)); }
    static void tb(List<DrawCmd> o, String s, float x, float y, int size, int c) { o.add(DrawCmd.text(safeText(s), x, y, size, c, true, false)); }
    static void tc(List<DrawCmd> o, String s, float x, float y, int size, int c) { o.add(DrawCmd.text(safeText(s), x, y, size, c, true, true)); }
    static void ts(List<DrawCmd> o, String s, float x, float y, int size, int c) {
        s = safeText(s);
        int a = (c >>> 24) & 0xFF;
        o.add(DrawCmd.text(s, x + 2, y + 2, size, ((a * 3 / 4) << 24), false, false));
        o.add(DrawCmd.text(s, x, y, size, c, false, false));
    }
    static void tsc(List<DrawCmd> o, String s, float x, float y, int size, int c) {
        s = safeText(s);
        int a = (c >>> 24) & 0xFF;
        o.add(DrawCmd.text(s, x + 2, y + 2, size, ((a * 4 / 5) << 24), true, true));
        o.add(DrawCmd.text(s, x, y, size, c, true, true));
    }
    static void img(List<DrawCmd> o, String name, float x, float y, float w, float h, boolean flip, int alpha) {
        o.add(DrawCmd.image(name, x, y, w, h, flip, alpha));
    }
    static void wrap(List<DrawCmd> o, String s, float x, float y, int size, int c, int maxChars, float lh) {
        for (String para : s.split("\n")) {
            StringBuilder line = new StringBuilder();
            for (String word : para.split(" ")) {
                if (line.length() > 0 && line.length() + 1 + word.length() > maxChars) {
                    ts(o, line.toString(), x, y, size, c); y += lh; line = new StringBuilder();
                }
                if (line.length() > 0) line.append(' ');
                line.append(word);
            }
            if (line.length() > 0) ts(o, line.toString(), x, y, size, c);
            y += lh;
        }
    }
    static float sx(float x) { return x / 1000f * W; }

    // Спрайт ногами строго на floorY, центр cx. Всегда внутри экрана.
    static void actor(List<DrawCmd> o, String name, float cx, float floorY, float h, float ratio, boolean flip, int alpha) {
        float w = h * ratio;
        cx = Math.max(w / 2f + 4f, Math.min(W - w / 2f - 4f, cx));
        if (alpha > 40) {
            o.add(DrawCmd.ellipse(cx, floorY - 3, w * 0.44f, 11, ((alpha * 155 / 255) << 24)));
        }
        img(o, name, cx - w / 2f, floorY - h, w, h, flip, alpha);
    }

    static void glow(List<DrawCmd> o, float x, float y, float rad, int rgb, int alpha) {
        for (int i = 4; i >= 1; i--)
            o.add(DrawCmd.circle(x, y, rad * i / 4f, ((Math.max(1, alpha / i)) << 24) | (rgb & 0xFFFFFF)));
    }

    static void vignette(List<DrawCmd> o, int strength) {
        for (int i = 0; i < 5; i++) {
            int a = strength * (5 - i) / 5;
            r(o, 0, i * 16, W, 16, (a << 24));
            r(o, 0, H - (i + 1) * 16, W, 16, (a << 24));
            r(o, i * 22, 0, 22, H, (a << 24));
            r(o, W - (i + 1) * 22, 0, 22, H, (a << 24));
        }
    }

    static void snow(Game g, List<DrawCmd> o, int count, float x0, float y0, float w, float h, float speed, int alpha) {
        Random rr = new Random(42);
        for (int i = 0; i < count; i++) {
            float sx0 = rr.nextFloat() * w;
            float sy0 = rr.nextFloat() * h;
            float spd = speed * (0.65f + rr.nextFloat() * 0.7f);
            float drift = (float) Math.sin(g.time * 1.4f + i) * 14f;
            float fx = x0 + ((sx0 + drift + g.time * 26f) % w + w) % w;
            float fy = y0 + (sy0 + g.time * spd) % h;
            float sz = (i % 5 == 0) ? 4f : (i % 3 == 0 ? 3f : 2f);
            r(o, fx, fy, sz, sz, (alpha << 24) | 0xE6F0FF);
        }
    }

    // Крупная читаемая иконка действия с векторной пиктограммой и подписью.
    static void icon(Game g, List<DrawCmd> o, String kind, String label, float x, float y) {
        float bob = (float) Math.sin(g.time * 3.0f + x * 0.01f) * 3f;
        float cy = y + bob;
        o.add(DrawCmd.circle(x, cy, 32, 0xE610151F));
        o.add(DrawCmd.circle(x, cy, 29, 0x33C8A05A));
        rrs(o, x - 32, cy - 32, 64, 64, 32, 0xF0C8A05A, 2);
        drawPictogram(o, kind, x, cy);
        if (label != null && !label.isEmpty()) {
            float lw = Math.max(132f, Math.min(210f, label.length() * 13f + 26f));
            float lx = Math.max(lw / 2f + 8f, Math.min(W - lw / 2f - 8f, x));
            rr(o, lx - lw / 2f, cy + 36, lw, 32, 8, 0xEB0E131D);
            rrs(o, lx - lw / 2f, cy + 36, lw, 32, 8, 0xB8C8A05A, 1);
            tsc(o, label, lx, cy + 59, 19, GOLD);
        }
    }

    // Векторные пиктограммы — никаких отсутствующих эмодзи-квадратов.
    static void drawPictogram(List<DrawCmd> o, String k, float x, float y) {
        int c = TEXT, gold = GOLD;
        if (k.equals("door")) {
            r(o, x - 12, y - 18, 24, 36, 0xFF4A311E);
            rrs(o, x - 12, y - 18, 24, 36, 2, gold, 2);
            o.add(DrawCmd.circle(x + 6, y, 3, gold));
            o.add(DrawCmd.line(x + 14, y, x + 22, y, gold, 3));
        } else if (k.equals("hide")) {
            r(o, x - 20, y + 8, 40, 6, gold);
            r(o, x - 20, y - 12, 5, 28, AMBER);
            r(o, x + 15, y - 12, 5, 28, AMBER);
            o.add(DrawCmd.circle(x - 6, y + 1, 5, c));
            o.add(DrawCmd.circle(x + 6, y + 1, 5, c));
            o.add(DrawCmd.circle(x - 6, y + 1, 2, 0xFF10151F));
            o.add(DrawCmd.circle(x + 6, y + 1, 2, 0xFF10151F));
        } else if (k.equals("note") || k.equals("riddle")) {
            rr(o, x - 14, y - 17, 28, 34, 3, 0xFFF2EDE4);
            o.add(DrawCmd.line(x - 9, y - 8, x + 9, y - 8, 0xFF3A3024, 2));
            o.add(DrawCmd.line(x - 9, y, x + 9, y, 0xFF3A3024, 2));
            o.add(DrawCmd.line(x - 9, y + 8, x + 5, y + 8, 0xFF3A3024, 2));
            if (k.equals("riddle")) tc(o, "?", x, y + 9, 26, 0xFF8C2424);
        } else if (k.equals("attack")) {
            o.add(DrawCmd.line(x - 14, y + 14, x + 14, y - 14, c, 5));
            o.add(DrawCmd.line(x - 14, y - 14, x + 14, y + 14, RED, 4));
            o.add(DrawCmd.circle(x, y, 6, gold));
        } else if (k.equals("help")) {
            o.add(DrawCmd.circle(x - 7, y - 5, 8, RED));
            o.add(DrawCmd.circle(x + 7, y - 5, 8, RED));
            o.add(DrawCmd.poly(new float[]{x - 15, y - 2, x + 15, y - 2, x, y + 16}, RED));
        } else if (k.equals("med")) {
            rr(o, x - 14, y - 14, 28, 28, 5, 0xFFF2EDE4);
            r(o, x - 4, y - 10, 8, 20, 0xFFC83434);
            r(o, x - 10, y - 4, 20, 8, 0xFFC83434);
        } else if (k.equals("key")) {
            o.add(DrawCmd.circle(x - 8, y, 8, gold));
            o.add(DrawCmd.circle(x - 8, y, 4, 0xFF10151F));
            o.add(DrawCmd.line(x, y, x + 16, y, gold, 4));
            o.add(DrawCmd.line(x + 10, y, x + 10, y + 8, gold, 3));
            o.add(DrawCmd.line(x + 15, y, x + 15, y + 6, gold, 3));
        } else if (k.equals("battery")) {
            rrs(o, x - 10, y - 13, 20, 28, 3, c, 2);
            r(o, x - 5, y - 17, 10, 4, c);
            r(o, x - 6, y - 4, 12, 15, gold);
        } else if (k.equals("talk")) {
            rr(o, x - 17, y - 13, 34, 22, 6, 0xFFF2EDE4);
            o.add(DrawCmd.poly(new float[]{x - 8, y + 8, x + 2, y + 8, x - 10, y + 18}, 0xFFF2EDE4));
            o.add(DrawCmd.circle(x - 7, y - 2, 2.5f, 0xFF1C1C1C));
            o.add(DrawCmd.circle(x, y - 2, 2.5f, 0xFF1C1C1C));
            o.add(DrawCmd.circle(x + 7, y - 2, 2.5f, 0xFF1C1C1C));
        } else if (k.equals("anomaly")) {
            o.add(DrawCmd.poly(new float[]{x, y - 18, x + 5, y - 5, x + 18, y, x + 5, y + 5, x, y + 18, x - 5, y + 5, x - 18, y, x - 5, y - 5}, gold));
        } else if (k.equals("smoke")) {
            o.add(DrawCmd.circle(x - 8, y + 4, 8, 0x99DFEEF2));
            o.add(DrawCmd.circle(x + 4, y - 4, 10, 0xB3DFEEF2));
            o.add(DrawCmd.circle(x + 12, y - 14, 6, 0x80DFEEF2));
            r(o, x - 16, y + 10, 26, 5, 0xFFE8E2D8);
            r(o, x + 10, y + 10, 5, 5, 0xFFFF6E40);
        } else if (k.equals("gun")) {
            r(o, x - 15, y - 8, 30, 9, c);
            r(o, x - 14, y, 10, 14, 0xFF7D6248);
            o.add(DrawCmd.circle(x + 17, y - 4, 4, gold));
        } else if (k.equals("ammo")) {
            for (int i = -1; i <= 1; i++) {
                r(o, x + i * 9 - 3, y - 6, 6, 18, gold);
                o.add(DrawCmd.circle(x + i * 9, y - 7, 3, 0xFFC87D3A));
            }
        } else if (k.equals("weapon")) {
            o.add(DrawCmd.line(x - 14, y + 14, x + 12, y - 12, c, 5));
            r(o, x + 4, y - 16, 14, 9, 0xFF9EA6B0);
        } else if (k.equals("backpack")) {
            rr(o, x - 14, y - 12, 28, 28, 5, 0xFF6B4C32);
            rrs(o, x - 14, y - 12, 28, 28, 5, gold, 2);
            r(o, x - 14, y - 2, 28, 4, gold);
            r(o, x - 4, y - 18, 8, 6, gold);
        } else if (k.equals("check")) {
            o.add(DrawCmd.poly(new float[]{x, y - 16, x + 17, y + 14, x - 17, y + 14}, GOLD));
            r(o, x - 2, y - 5, 4, 11, 0xFF141822);
            o.add(DrawCmd.circle(x, y + 10, 2.5f, 0xFF141822));
        } else {
            // Рука/поиск (loot/search).
            o.add(DrawCmd.circle(x - 2, y - 2, 10, 0x00000000));
            rrs(o, x - 13, y - 13, 20, 20, 10, c, 3);
            o.add(DrawCmd.line(x + 4, y + 4, x + 16, y + 16, gold, 4));
        }
    }

    static void lantern(List<DrawCmd> o, float x, float y, float sway, boolean lit, float flicker) {
        float lx = x + sway;
        o.add(DrawCmd.line(x, y - 30, lx, y - 14, AMBER, 3));
        rr(o, lx - 10, y - 14, 20, 5, 2, 0xFF3A2E22);
        r(o, lx - 12, y - 9, 24, 28, 0xFF241A12);
        if (lit) {
            int ga = (int) (90 * flicker);
            glow(o, lx, y + 5, 40, 0xFFBE5A, ga);
            r(o, lx - 7, y - 5, 14, 20, 0xFFFFD98A);
            r(o, lx - 3, y - 2, 6, 13, 0xFFFFF6DC);
        } else {
            r(o, lx - 7, y - 5, 14, 20, 0xFF4A4238);
        }
        o.add(DrawCmd.line(lx - 12, y - 9, lx - 12, y + 19, AMBER, 2));
        o.add(DrawCmd.line(lx + 12, y - 9, lx + 12, y + 19, AMBER, 2));
        rr(o, lx - 10, y + 19, 20, 5, 2, 0xFF3A2E22);
    }

    static void dust(Game g, List<DrawCmd> o) {
        Random rr = new Random(7);
        for (int i = 0; i < 65; i++) {
            float x = (rr.nextInt(W) + (int) (g.time * 10)) % W;
            float y = 96 + (rr.nextInt(520) + (int) Math.sin(g.time + i) * 4);
            r(o, x, y, 2, 2, 0x45FFEED2);
        }
    }

    public static List<DrawCmd> frame(Game g) {
        List<DrawCmd> o = new ArrayList<>();
        float shakeX = g.shakeT > 0 ? (float) Math.sin(g.time * 95) * 7f * Math.min(1f, g.shakeT / 0.22f) : 0;
        float shakeY = g.shakeT > 0 ? (float) Math.cos(g.time * 115) * 4f * Math.min(1f, g.shakeT / 0.22f) : 0;

        switch (g.state) {
            case Game.MENU: menu(g, o); break;
            case Game.HELP: help(g, o); break;
            case Game.JOURNAL: journal(g, o); break;
            case Game.INTRO: intro(g, o); break;
            case Game.END: end(g, o); break;
            default: play(g, o); if (g.state == Game.EVENT) event(g, o); break;
        }

        if (g.screenFlashT > 0) {
            int baseA = (g.screenFlashColor >>> 24) & 0xFF;
            int a = (int) (baseA * Math.min(1f, g.screenFlashT / 0.14f));
            r(o, 0, 0, W, H, (a << 24) | (g.screenFlashColor & 0xFFFFFF));
        }

        if (g.transitionT > 0 && g.state == Game.PLAY) {
            float f = Math.min(1f, g.transitionT / 0.45f);
            r(o, 0, 0, W, H, ((int) (200 * f) << 24) | 0x05070A);
            if (!g.transitionLabel.isEmpty() && f > 0.25f) {
                int ta = (int) (255 * Math.min(1f, f * 1.4f));
                tsc(o, g.transitionLabel, 640, 368, 36, (ta << 24) | (GOLD & 0xFFFFFF));
            }
        }

        if (shakeX != 0 || shakeY != 0) {
            for (DrawCmd d : o) {
                d.x += shakeX; d.y += shakeY;
                if (d.type == DrawCmd.LINE) { d.w += shakeX; d.h += shakeY; }
                if (d.pts != null) for (int i = 0; i < d.pts.length; i++) d.pts[i] += (i % 2 == 0 ? shakeX : shakeY);
            }
        }

        // Отрисовка кнопок поверх сцены (единый стиль, подсветка нажатия и disabled).
        for (Btn b : buttons(g)) {
            if (!b.draw) continue;
            boolean isPressed = b.id != null && b.id.equals(g.pressedId);
            int fill = b.disabled ? BTN_DIS
                : (b.style == 1 ? (isPressed ? 0xF03A2D18 : 0xEB221C14)
                : (b.style == 2 ? (isPressed ? 0xF0612020 : BTN_ATK)
                : (b.style == 3 ? (isPressed ? 0xF0264A32 : BTN_ACT)
                : (isPressed ? BTN_HI : BTN))));
            int stroke = b.disabled ? 0x66787064
                : (b.style == 1 ? 0xF5E8B34B
                : (b.style == 2 ? 0xF5FF6E64
                : (b.style == 3 ? 0xF07BC47F
                : 0xDFC8A05A)));
            int txtCol = b.disabled ? 0x99A8A094 : (b.style == 1 ? 0xFFFFE7AE : TEXT);
            float rad = b.style == 4 ? 8f : 12f;
            float dy = isPressed ? 2f : 0f;
            if (!b.disabled && (b.style == 1 || b.style == 2))
                rr(o, b.x - 2, b.y + 3, b.w + 4, b.h + 2, rad + 2, 0x55000000);
            rr(o, b.x, b.y + dy, b.w, b.h, rad, fill);
            rrs(o, b.x, b.y + dy, b.w, b.h, rad, stroke, b.style == 1 || b.style == 2 ? 3 : 2);
            int len = b.label.length();
            int size;
            if (b.style == 4) size = len > 8 ? 15 : 17;
            else if (b.w <= 146) size = len > 10 ? 17 : 20;
            else if (b.w <= 300) size = len > 17 ? 17 : (len > 12 ? 20 : 24);
            else if (len > 42) size = 18;
            else if (len > 28) size = 21;
            else size = 26;
            tsc(o, b.label, b.x + b.w / 2f, b.y + dy + b.h / 2f + size * 0.35f, size, txtCol);
        }

        // Круги от касаний (мгновенный отклик, правило 13).
        for (Game.Ripple rp : g.ripples) {
            float p = 1f - rp.t / rp.maxT;
            float rad = 10f + p * 36f;
            int a = (int) (180 * (1f - p));
            rrs(o, rp.x - rad, rp.y - rad, rad * 2, rad * 2, rad, (a << 24) | (rp.color & 0xFFFFFF), 2);
        }
        return o;
    }

    // ---------- Коридор: bg_corridor внутри [52..1228], двери строго на Game.DOOR_X ----------
    static void corridor(Game g, List<DrawCmd> o, Game.Wagon w) {
        // Лёгкое покачивание вагона от стука колёс.
        float swayY = (float) Math.sin(g.time * 4.2f) * 1.4f;
        r(o, 0, 82, W, H - 82, 0xFF0A0D12);
        img(o, "bg_corridor", CORR_X0, swayY, CORR_W, H, false, 255);
        // Снег за 4 синими окнами коридора (x = 199, 448, 697, 944 в пространстве bg_corridor).
        float[] winX = {199f, 448f, 697f, 944f};
        for (float wx : winX) {
            float rx = CORR_X0 + wx / 1000f * CORR_W - 44f;
            snow(g, o, 7, rx, 200f + swayY, 88f, 205f, 42f, 115);
        }
        // Тёплая цветокоррекция от ламп текущего вагона.
        if (w != null) r(o, 0, 84, W, H - 84, (0x16 << 24) | (Content.WAGON_LIGHT[w.light] & 0xFFFFFF));

        // Металлические рамы межвагонных переходов слева и справа.
        r(o, 0, 84, CORR_X0, H - 84, 0xFF141820);
        r(o, CORR_X0 - 4, 84, 4, H - 84, 0xFF3A3024);
        r(o, CORR_X0 + CORR_W, 84, W - (CORR_X0 + CORR_W), H - 84, 0xFF141820);
        r(o, CORR_X0 + CORR_W, 84, 4, H - 84, 0xFF3A3024);

        // Таблички направлений строго вне зоны КУПЕ 1 (x=95..207) и КУПЕ 4 (x=955..1067).
        boolean rightLocked = w != null && w.locked && !w.unlocked;
        rr(o, W - 202, 168, 192, 46, 8, rightLocked ? 0xEB4A1818 : 0xE6141A24);
        rrs(o, W - 202, 168, 192, 46, 8, rightLocked ? RED : GOLD, 2);
        tsc(o, g.wagon == 1 ? "ЛОКОМОТИВ >" : (rightLocked ? "ЗАКРЫТО >" : "ВАГОН " + (g.wagon - 1) + " >"), W - 106, 198, 18, rightLocked ? RED : GOLD);

        rr(o, 6, 232, 82, 54, 8, 0xE6141A24);
        rrs(o, 6, 232, 82, 54, 8, 0xAA8A8274, 2);
        if (g.wagon < Game.WAGONS) {
            tsc(o, "< ВАГ.", 47, 255, 14, DIM);
            tsc(o, "" + (g.wagon + 1), 47, 276, 18, TEXT);
        } else {
            tsc(o, "ТУПИК", 47, 265, 14, DIM);
        }

        // 4 двери купе: таблички и подсветка точно по центрам Game.DOOR_X.
        for (int i = 0; i < 4; i++) {
            float cx = sx(Game.DOOR_X[i]);
            boolean near = Math.abs(g.px - Game.DOOR_X[i]) < 56;
            boolean opening = g.doorOpenT > 0 && g.doorOpenIdx == i;
            if (near || opening) {
                glow(o, cx, 390, 130, 0xFFBE5A, opening ? 110 : 55);
                if (opening) r(o, cx - 44, 210, 88, 345, ((int) (130 * (g.doorOpenT / 0.55f)) << 24) | 0xFFD990);
                rrs(o, cx - 52, 200, 104, 360, 6, 0xFFFFD94D, 3);
            }
            // Латунная табличка номера над дверью (y=170..202 — ниже баннера y<=162).
            rr(o, cx - 56, 168, 112, 34, 6, 0xFFC8A05A);
            rrs(o, cx - 56, 168, 112, 34, 6, 0xFF3A2814, 2);
            tc(o, "КУПЕ " + (i + 1), cx, 193, 21, 0xFF1D130E);
            if (w != null) {
                rr(o, cx - 72, 540, 144, 28, 6, 0xDC11161F);
                tc(o, Content.COMP_SIGNS[w.sign[i]], cx, 560, 15, DIM);
            }
            if (w != null && w.chalk[i]) {
                rr(o, cx - 50, 574, 100, 24, 5, 0xCC11161F);
                tc(o, "+ был здесь", cx, 591, 15, GREEN);
            }
            boolean enemyInside = false;
            if (w != null) for (Game.Enemy e : w.enemies) if (!e.dead && e.loc == i) enemyInside = true;
            if (enemyInside) {
                rr(o, cx - 78, 208, 156, 28, 6, 0xE65A1616);
                rrs(o, cx - 78, 208, 156, 28, 6, RED, 1);
                tc(o, "! внутри враг", cx, 228, 16, 0xFFFFCFC8);
            }
        }
        // Служебный переход между купе 2 и 3.
        if (w != null && w.shortcut && g.wagon > 1) {
            float scx = sx(Game.SHORTCUT_X);
            glow(o, scx, 340, 80, 0x9FD8C9, 55);
            icon(g, o, "door", "СЛУЖ. ПЕРЕХОД", scx, 330);
        }
    }

    // ---------- Купе: 5 уникальных фонов, честный интерьер без призрачных спрайтов ----------
    static String compBg(Game g) {
        Game.Wagon w = g.cur();
        if (w == null || g.comp < 0) return "bg_compartment";
        switch (w.decor[g.comp]) {
            case 3: case 6: return "bg_comp_kid";           // игрушка / гитара
            case 5: case 9: return "bg_comp_wedding";       // цветы / свадебное платье
            case 0: case 8: return "bg_comp_military";      // шинель / саквояж
            case 4: case 10: case 11: return "bg_comp_burnt"; // фото к стене / письма / клетка
            default: return "bg_compartment";               // самовар / книги / карты
        }
    }

    static void compartment(Game g, List<DrawCmd> o) {
        float swayY = (float) Math.sin(g.time * 4.2f) * 1.1f;
        img(o, compBg(g), 0, swayY, W, H, false, 255);
        r(o, 0, 0, W, H, 0x1F000810);
        // Падающий снег за окном купе.
        snow(g, o, 18, 420f, 180f + swayY, 390f, 240f, 44f, 110);

        // Выход справа (точно совпадает с нарисованной дверью во всех 5 фонах купе).
        boolean near = g.px > Game.EXIT_X - 130;
        if (near) {
            glow(o, 1110, 380, 175, 0xFFBE5A, 65);
            rrs(o, 1020, 180, 182, 415, 6, 0xFFFFD94D, 3);
        }
        rr(o, 1020, 168, 196, 48, 8, 0xEA1A4F2F);
        rrs(o, 1020, 168, 196, 48, 8, GREEN, 2);
        tsc(o, "ВЫХОД >", 1118, 200, 24, 0xFFFFFFFF);
        rr(o, 1038, 222, 160, 26, 6, 0xD810151F);
        tc(o, "в коридор", 1118, 241, 17, GOLD);

        // Короткая подпись обстановки купе (внизу-сверху не перекрывает окно).
        Game.Wagon w = g.cur();
        if (w != null && g.comp >= 0) {
            rr(o, 340, 166, 600, 56, 10, 0xD80E131D);
            rrs(o, 340, 166, 600, 56, 10, 0x66C8A05A, 1);
            tsc(o, Content.COMP_DECOR[w.decor[g.comp]], 640, 190, 19, TEXT);
            tc(o, Content.COMP_PASSENGER[w.passenger[g.comp]], 640, 214, 17, DIM);
        }

        if (!g.hidden) {
            // Иконка пряток у нижней полки слева.
            icon(g, o, "hide", "СПРЯТАТЬСЯ", 150, 486);
            String act = g.compActionLabel();
            if (!act.isEmpty()) {
                String k = act.equals("ОБЫСКАТЬ") ? "search"
                    : act.equals("ПОГОВОРИТЬ") ? "talk"
                    : act.equals("ЗАГАДКА") ? "riddle"
                    : act.equals("ПОМОЧЬ") ? "help"
                    : act.equals("ПРОВЕРИТЬ") ? "check" : "anomaly";
                icon(g, o, k, act, 640, 286);
            } else {
                icon(g, o, "note", "ЗАПИСКА", 640, 358);
            }
        }
    }

    // ---------- Тамбур-курилка: сейф-зона на новом bg_smoking.png ----------
    static void smokingRoom(Game g, List<DrawCmd> o) {
        float swayY = (float) Math.sin(g.time * 4.2f) * 1.1f;
        img(o, "bg_smoking", 0, swayY, W, H, false, 255);
        r(o, 0, 0, W, H, 0x14180C06);
        snow(g, o, 18, 496f, 200f + swayY, 290f, 180f, 48f, 125);
        glow(o, 640, 165, 220, 0xFFBE5A, 55);

        // Мягкий анимированный дым от пепельницы (правее скамьи).
        for (int i = 0; i < 6; i++) {
            float ph = (g.time * 0.45f + i / 6f) % 1f;
            float sy = 482f - ph * 145f;
            float sxp = 830f + (float) Math.sin(g.time * 1.6f + i * 1.3f) * (8f + ph * 18f);
            float rad = 6f + ph * 22f;
            int a = (int) (70 * (1f - ph));
            o.add(DrawCmd.circle(sxp, sy, rad, (a << 24) | 0xD8E4E8));
        }

        // Таблички вагонов слева и справа (вперёд всегда вправо!).
        rr(o, 36, 174, 184, 48, 8, 0xEA141A24);
        rrs(o, 36, 174, 184, 48, 8, DIM, 2);
        tsc(o, "← ВАГОН " + g.smokeLeftWagon, 128, 206, 20, TEXT);

        rr(o, W - 220, 174, 184, 48, 8, 0xEA1A2D1E);
        rrs(o, W - 220, 174, 184, 48, 8, GOLD, 2);
        tsc(o, "ВАГОН " + g.smokeRightWagon + " →", W - 128, 206, 20, GOLD);

        rr(o, 420, 168, 440, 34, 8, 0xD80E1418);
        rrs(o, 420, 168, 440, 34, 8, 0x889FD8C9, 1);
        tsc(o, "СЕЙФ-ЗОНА · ВРАГИ СЮДА НЕ ЗАХОДЯТ", 640, 192, 17, TEAL);

        icon(g, o, "smoke", g.smokeRested ? "ПЕРЕДОХНУТЬ" : "ОТДЫХ (+ЗД)", 640, 276);
    }

    // ---------- Герой: 17 плавных анимаций, ноги строго на floorY ----------
    static void hero(Game g, List<DrawCmd> o, float hx, float floor) {
        float bob = 0, squash = 1f, lean = g.visualTilt * 4f, alpha = 255;
        String badge = null;
        if (g.moving && !g.hidden) bob = Math.abs((float) Math.sin(g.walkT * Math.PI * 2)) * 3.5f;
        else bob = (float) Math.sin(g.time * 2.2f) * 2f;

        if (g.animT > 0) {
            float p = 1f - g.animT / g.animDur, curve = (float) Math.sin(p * Math.PI);
            switch (g.anim) {
                case "pickup": squash = 1f - 0.22f * curve; lean += g.facing * 16 * curve; badge = "+"; break;
                case "door": lean += g.facing * 14 * curve; alpha = 255 - (int) (85 * curve); break;
                case "hide": case "unhide": squash = 1f - 0.45f * curve; break;
                case "eat": lean += g.facing * 6 * curve; badge = "+ЗД"; break;
                case "med": lean += -g.facing * 5 * curve; badge = "++"; break;
                case "note": lean += g.facing * 9 * curve; badge = "..."; break;
                case "block": squash = 1f - 0.08f * curve; lean += -g.facing * 10 * curve; break;
                case "dodge": squash = 1f - 0.25f * curve; lean += g.facing * 24 * curve; break;
                case "hurt": lean += -g.facing * 20 * curve; squash = 1f - 0.08f * curve; break;
                case "death": squash = 1f - 0.50f * p; alpha = 255 - (int) (75 * p); break;
                case "no": lean += (float) Math.sin(p * Math.PI * 4) * 7; break;
                case "smoke": squash = 1f - 0.16f * curve; badge = "отдых"; break;
                case "turn": break;
            }
        }

        if (g.hidden) {
            // Герой пригнулся под нижней левой полкой: видна голова, плечо и шкала дыхания.
            float ex = 228f;
            glow(o, ex, 590, 90, 0xFFE9B0, 48);
            rr(o, ex - 108, 540, 216, 100, 10, 0xE60E0A08);
            actor(o, "hero0", ex, floor, 168, HERO_RATIO, g.facing < 0, 255);
            r(o, ex - 112, 602, 224, 38, 0xEA1C140E);
            rrs(o, ex - 112, 602, 224, 38, 4, 0xAA5A402A, 2);
            rr(o, ex - 112, 482, 224, 34, 8, 0xEB0E131D);
            tsc(o, g.breathT > 0 ? "НЕ ДЫШИШЬ" : "ПОД ПОЛКОЙ", ex, 506, 19, g.breathT > 0 ? TEAL : GOLD);
            if (g.breathT > 0) {
                rr(o, ex - 90, 520, 180, 10, 4, 0xCC181C26);
                rr(o, ex - 90, 520, 180 * Math.min(1f, g.breathT / 2.2f), 10, 4, TEAL);
            }
            return;
        }

        // Полупрозрачный след при уклонении.
        if (g.dodgeT > 0.12f) {
            int ga = (int) (110 * (g.dodgeT / 0.45f));
            actor(o, "hero1", sx(g.dodgeGhostX), floor, 290, HERO_RATIO, g.dodgeDir < 0, ga);
        }

        int fr;
        float lunge = 0;
        if (g.attackT > 0) {
            float p = 1f - g.attackT / 0.38f;
            fr = p < 0.35f ? 1 : 2;
            lunge = g.facing * (p < 0.35f ? -18f * (p / 0.35f) : 44f * (float) Math.sin((p - 0.35f) / 0.65f * Math.PI));
        } else {
            fr = g.moving ? ((int) (g.walkT * 8)) % 4 : 0;
        }

        float h = 292f * squash;
        float turnScale = g.turnT > 0 ? Math.abs((float) Math.cos((1f - g.turnT / 0.22f) * Math.PI)) : 1f;
        glow(o, hx + lean, floor - 148, 120, 0xFFE9B0, 42);
        actor(o, "hero" + fr, hx + lean + lunge, floor - bob * 0.4f, h, HERO_RATIO * (0.40f + 0.60f * turnScale), g.facing < 0, (int) alpha);

        // Качающийся фонарь в руке с мерцанием при низком заряде батареи.
        boolean lit = g.flashlight && g.battery > 0;
        float flicker = (lit && g.battery < 22f) ? (0.55f + 0.45f * (float) Math.sin(g.time * 28f)) : 1f;
        float sway = (g.moving ? (float) Math.sin(g.walkT * Math.PI * 2) * 8f : (float) Math.sin(g.time * 2f) * 2f)
            + (g.turnT > 0 ? g.facing * 12f * (g.turnT / 0.22f) : 0);
        lantern(o, hx + lean + lunge + g.facing * 52f, floor - 142f - bob * 0.4f, sway, lit, flicker);

        // Изогнутая дуга удара (серп из сегментов).
        if (g.attackT > 0) {
            float p = 1f - g.attackT / 0.38f;
            if (p > 0.25f) {
                float cx0 = hx + g.facing * 26f, cy0 = floor - 160f;
                int segs = 7;
                for (int i = 0; i < segs; i++) {
                    double a0 = -1.15 + i * 2.15 / segs;
                    double a1 = -1.15 + (i + 1) * 2.15 / segs;
                    float x0 = cx0 + g.facing * (float) (Math.cos(a0) * 112);
                    float y0 = cy0 + (float) (Math.sin(a0) * 96);
                    float x1 = cx0 + g.facing * (float) (Math.cos(a1) * 112);
                    float y1 = cy0 + (float) (Math.sin(a1) * 96);
                    o.add(DrawCmd.line(x0, y0, x1, y1, 0xCCFFD94D, 10 - i / 2));
                    o.add(DrawCmd.line(x0, y0, x1, y1, 0xFFFFF6DE, 4));
                }
            }
        }
        // Трассер и вспышка выстрела.
        if (g.muzzleT > 0) {
            float mx = sx(g.muzzleX), hxEnd = sx(g.muzzleHitX), my = floor - 158f;
            o.add(DrawCmd.line(mx, my, hxEnd, my, 0xEEFFF2C0, 4));
            glow(o, mx, my, 58, 0xFFD94D, 160);
        }
        // Щит блока.
        if (g.blockT > 0) {
            float bx = hx + g.facing * 68f;
            rr(o, bx - 6, floor - 252, 12, 190, 6, 0xAA9FD8C9);
            o.add(DrawCmd.line(bx, floor - 258, bx, floor - 56, 0xFFF2EDE4, 4));
            tsc(o, "БЛОК", bx, floor - 270, 19, TEAL);
        }
        if (badge != null) tsc(o, badge, hx + lean, floor - h - 24, 24, GOLD);
    }

    static void play(Game g, List<DrawCmd> o) {
        boolean comp = g.comp >= 0;
        float floor = g.smoking ? FLOOR_SMOKE : (comp ? FLOOR_COMP : FLOOR_CORR);
        Game.Wagon w = g.cur();

        if (g.smoking) smokingRoom(g, o);
        else if (comp) compartment(g, o);
        else corridor(g, o, w);

        // Находки на полу/столе (с мягким свечением).
        if (w != null && !g.smoking) {
            for (Game.Loot l : w.loot) {
                if (l.taken || l.comp != g.comp) continue;
                float x = sx(l.x);
                float bob = (float) Math.sin(g.time * 3.8f + l.x) * 4f;
                glow(o, x, 500 + bob, 50, 0xFFC878, 70);
                String k = l.kind.equals("memory") ? "anomaly" : l.kind;
                icon(g, o, k, g.lootName(l.kind), x, 466 + bob);
            }
        }

        // Темнота (аномалия «Обратный свет» делает её гуще). До актёров, чтобы герой не пропадал.
        if (!g.smoking) {
            if (!(g.flashlight && g.battery > 0)) {
                r(o, 0, 84, W, H - 84, (w != null && w.anomaly == 3) ? 0x99000008 : 0x62000008);
            } else if (w != null && w.anomaly == 3) {
                r(o, 0, 84, W, H - 84, 0x3A00000C);
            } else if (w != null && w.anomaly == 5) {
                r(o, 0, 84, W, H - 84, 0x20181028);
            }
        }

        // Враги сценария (плюс плавная анимация смерти).
        if (w != null && !g.smoking) {
            for (Game.Enemy e : w.enemies) {
                if (e.loc != g.comp) continue;
                if (e.dead && e.deathT <= 0) continue;
                float x = sx(e.x);
                int si = ENEMY_SPRITE[g.scenario];
                int fr = ((int) (g.time * 3 + e.x)) % 2;
                float baseH = g.scenario == 2 ? 240f : 292f;
                float h = baseH, alpha = 255f;
                if (e.dead) {
                    float p = 1f - e.deathT / 0.65f;
                    h = baseH * (1f - 0.52f * p);
                    alpha = 255f * (1f - p);
                }
                float lunge = (!e.dead && e.lungeT > 0) ? (e.x > g.px ? -26f : 26f) * (e.lungeT / 0.25f) : 0f;
                float stagger = (!e.dead && e.staggerT > 0) ? (e.x > g.px ? 14f : -14f) * (e.staggerT / 0.38f) : 0f;
                float bob = e.dead ? 0f : Math.abs((float) Math.sin(g.time * 5 + e.x)) * 3.5f;

                if (!e.dead && e.flashT > 0) {
                    o.add(DrawCmd.circle(x + stagger, floor - h / 2f, 92, 0x55FF4030));
                    o.add(DrawCmd.circle(x + stagger, floor - h / 2f, 52, 0x77FFD94D));
                }
                if (!e.dead && e.windup > 0.12f) {
                    o.add(DrawCmd.circle(x, floor - h / 2f, 108, 0x44FF4A42));
                    rrs(o, x - 62, floor - h - 18, 124, h + 16, 12, RED, 3);
                }
                actor(o, "enemy" + si + "_" + fr, x + stagger + lunge, floor - bob, h, ENEMY_RATIO[si], e.x > g.px, (int) alpha);
                if (!e.dead) {
                    rr(o, x - 56, floor - h - 26, 112, 12, 5, 0xE628282E);
                    rr(o, x - 56, floor - h - 26, 112 * Math.max(0, e.hp / e.maxHp), 12, 5, 0xFFE05252);
                    tsc(o, "" + (int) Math.ceil(Math.max(0, e.hp)), x, floor - h - 34, 17, TEXT);
                    icon(g, o, "attack", "БИТЬ", x, floor - h - 92);
                    if (e.windup > 0.12f) tsc(o, "!", x + 64, floor - h - 42, 48, RED);
                }
            }
        }

        // Он: Смерть / Перевозчик / Компостер.
        if (!g.smoking && g.mWagon == g.wagon && g.mLoc == g.comp) {
            float x = sx(g.mX);
            int fr = ((int) (g.time * 2.4f)) % 4;
            float h = 368f, wid = h * COND_RATIO;
            boolean flip = g.mLeaving ? false : (g.mX > g.px);
            glow(o, x, floor - h / 2f, 160, 0x0A1428, 95);
            actor(o, "conductor" + fr, x, floor, h, COND_RATIO, flip, 255);
            float sway = (float) Math.sin(g.time * 1.8f) * 7f;
            float lx = x + (flip ? -wid * 0.42f : wid * 0.42f) + sway, ly = floor - h * 0.50f;
            glow(o, lx, ly, 96, 0xFFBE5A, 85);
            String mLbl = g.mLeaving ? "ОН УХОДИТ..." : "ОН · билет не пробит";
            float tx = Math.max(150f, Math.min(W - 150f, x));
            rr(o, tx - 118, floor - h - 40, 236, 30, 7, 0xE62A0D0D);
            rrs(o, tx - 118, floor - h - 40, 236, 30, 7, RED, 1);
            tsc(o, mLbl, tx, floor - h - 18, 18, RED);
        }

        // Герой поверх мира.
        float hx = sx(g.displayPx);
        hero(g, o, hx, floor);

        // Конус тёплого фонаря (прозрачный, героя не закрывает).
        if (g.flashlight && g.battery > 0 && !g.hidden && !g.smoking) {
            float flicker = g.battery < 22f ? (0.60f + 0.40f * (float) Math.sin(g.time * 28f)) : 1f;
            float fx = hx + g.facing * 52f, fy = floor - 140f;
            for (int i = 5; i >= 1; i--) {
                int a = (int) ((26 - i * 3) * flicker);
                o.add(DrawCmd.ellipse(fx + g.facing * i * 50f, fy + 4, i * 74f, i * 44f, (a << 24) | 0xFFDC96));
            }
            glow(o, fx, fy, 68, 0xFFE9B0, (int) (75 * flicker));
        }

        // Галлюцинации по краям при низком рассудке.
        if (g.sanity < 30 && !g.smoking) {
            int si = ENEMY_SPRITE[g.scenario];
            actor(o, "enemy" + si + "_0", 110, floor, 286, ENEMY_RATIO[si], false, 70);
            actor(o, "enemy" + si + "_1", W - 110, floor, 286, ENEMY_RATIO[si], true, 70);
        }

        dust(g, o);
        vignette(o, g.smoking ? 65 : 88);
        if (g.hurtT > 0) r(o, 0, 0, W, H, ((int) (70 * Math.min(1f, g.hurtT / 0.45f)) << 24) | 0xAA1111);

        // Частицы (искры, кровь, пыль шагов).
        for (Game.Particle pt : g.particles) {
            int a = (int) (255 * Math.min(1f, pt.t / Math.max(0.1f, pt.maxT)));
            o.add(DrawCmd.circle(sx(pt.x), pt.y, pt.size, (a << 24) | (pt.color & 0xFFFFFF)));
        }
        // Всплывающие тексты.
        for (Game.FloatText f : g.floats) {
            int a = (int) (255 * Math.min(1f, f.t / 0.5f));
            tsc(o, f.text, sx(f.x), f.y, 30, (a << 24) | (f.color & 0xFFFFFF));
        }
        hud(g, o);
    }

    static String objective(Game g) {
        if (g.state != Game.PLAY && g.state != Game.EVENT) return "";
        if (g.smoking) return "Курилка. Передохни. Справа — вагон " + g.smokeRightWagon + ", слева — вагон " + g.smokeLeftWagon + ".";
        if (g.hidden) return "Ты под полкой. Жми «НЕ ДЫШАТЬ» или держи палец. «ВЫЛЕЗТИ» — когда уйдёт.";
        if (g.enemyHere()) return "Враг рядом! Жми УДАРИТЬ справа, БЛОК или УКЛОН.";
        if (g.mWagon == g.wagon && g.mLoc == g.comp) return "ОН ЗДЕСЬ. Уходи в другой вагон или прячься в купе под полку!";
        if (g.comp >= 0) return "Купе " + (g.comp + 1) + ". Выход — дверь справа. Под полкой слева можно спрятаться.";
        Game.Wagon w = g.cur();
        if (w != null && w.locked && !w.unlocked) return "Переход закрыт. Найди ключ в одном из купе этого вагона.";
        if (g.wagonsPassed == 0) return "Держи палец справа — идти к локомотиву. Тап по двери или ВОЙТИ — купе.";
        return "Вагон " + g.wagon + ". Вперёд — вправо, к локомотиву (вагон 1).";
    }

    static void bar(List<DrawCmd> o, float x, float y, float w, float frac, int c, String label) {
        rr(o, x, y, w, 24, 6, 0xEA171C26);
        float fw = w * Math.max(0, Math.min(1, frac));
        if (fw > 4) rr(o, x, y, fw, 24, 6, c);
        rrs(o, x, y, w, 24, 6, 0x66C8A05A, 1);
        tsc(o, label, x + w / 2f, y + 18, 16, 0xFFFFFFFF);
    }

    static void hud(Game g, List<DrawCmd> o) {
        r(o, 0, 0, W, 84, 0xEE070A10);
        o.add(DrawCmd.line(0, 84, W, 84, AMBER, 2));

        // Строка 1 (y=10..34).
        String loc = g.smoking ? "КУРИЛКА · " + g.smokeLeftWagon + " ↔ " + g.smokeRightWagon
            : "ВАГОН " + g.wagon + "/" + Game.WAGONS + (g.comp >= 0 ? " · КУПЕ " + (g.comp + 1) : " · КОРИДОР");
        tb(o, loc, 18, 30, 21, TEXT);

        String inv = "Ключи: " + g.keys + "  ·  Память: " + g.memories + "/5  ·  "
            + (g.weapon.isEmpty() ? "Кулаки" : g.weapon + " x" + g.weaponDur);
        tsc(o, inv, 650, 30, 17, DIM);

        Game.Wagon w = g.cur();
        boolean silenced = w != null && w.anomaly == 0;
        int md = g.monsterDistance();
        String warn = silenced ? "Тишина..." : (md == 0 ? "ОН В ЭТОМ ВАГОНЕ!" : (md == 1 ? "Фонарь за стеной..." : "Он: " + md + " ваг."));
        tsc(o, warn, 1085, 30, 18, (!silenced && md <= 1) ? RED : DIM);

        // Строка 2 (y=46..72): 4 скруглённых шкалы + название истории.
        bar(o, 18, 48, 200, g.hp / 100f, 0xFFD94A4A, "ЗДОР. " + (int) Math.ceil(Math.max(0, g.hp)));
        bar(o, 228, 48, 200, g.sanity / 100f, 0xFF8C6CC7, "РАСС. " + (int) Math.ceil(Math.max(0, g.sanity)));
        bar(o, 438, 48, 200, g.battery / 100f, 0xFFC9922A, "ФОНАРЬ " + (int) Math.ceil(Math.max(0, g.battery)));
        bar(o, 648, 48, 200, g.stamina / 100f, 0xFF56A85C, "ВЫНОС. " + (int) Math.ceil(Math.max(0, g.stamina)));
        tsc(o, g.sc().title, 1068, 66, 17, g.sc().accent);

        // Полоса цели (y=90..126) — автоматически сдвигается вправо от верхних кнопок!
        String obj = objective(g);
        if (!obj.isEmpty() && g.state == Game.PLAY) {
            float leftEnd = 114f;
            if (g.meta.verbs[0]) leftEnd += 108f;
            if (g.comp >= 0 && !g.smoking && g.meta.verbs[1]) leftEnd += 114f;
            if (g.comp >= 0 && !g.smoking && g.meta.verbs[4]) leftEnd += 120f;
            float ox = Math.max(leftEnd + 8f, 190f);
            float ow = W - ox - 14f;
            rr(o, ox, 90, ow, 36, 8, 0xDC0E131D);
            rrs(o, ox, 90, ow, 36, 8, 0x66C8A05A, 1);
            tsc(o, obj, ox + ow / 2f, 115, ow < 820 ? 16 : 18, GOLD);
        }
        // Баннер вагона/локации (y=130..162 — строго выше дверных табличек y=168!).
        if (g.bannerT > 0 && g.state == Game.PLAY) {
            int ba = (int) (235 * Math.min(1f, g.bannerT / 0.6f));
            rr(o, 210, 130, 860, 32, 8, (ba << 24) | 0x261D14);
            tsc(o, g.banner, 640, 152, 18, (Math.min(255, ba + 20) << 24) | (GOLD & 0xFFFFFF));
        }
        // Сообщение (всегда выше нижней панели и не закрывает героя под полкой!).
        if (g.msgT > 0 && g.state == Game.PLAY) {
            boolean combatAct = g.enemyHere() && !g.smoking && !g.hidden && hasActionBtn(g);
            float mx = g.hidden ? 360f : (combatAct ? 156f : 190f);
            float mw = g.hidden ? 896f : (combatAct ? 580f : 900f);
            float my = 552f;
            rr(o, mx, my, mw, 48, 10, 0xEB0F141E);
            rrs(o, mx, my, mw, 48, 10, 0x88C8A05A, 1);
            tsc(o, g.message, mx + mw / 2f, my + 31, combatAct ? 16 : 19, TEXT);
        }
    }

    static void menu(Game g, List<DrawCmd> o) {
        img(o, "bg_menu", 0, 0, W, H, false, 255);
        r(o, 0, 0, W, H, 0x48050A12);
        snow(g, o, 55, 0, 0, W, H, 52f, 130);
        // Герой слева, Контролёр справа — стоят строго на одной линии пола.
        glow(o, 220, 495, 135, 0xFFE9B0, 62);
        actor(o, "hero0", 220, 672, 340, HERO_RATIO, false, 255);
        glow(o, 1060, 455, 160, 0xFFBE5A, 92);
        actor(o, "conductor0", 1060, 672, 415, COND_RATIO, true, 248);
        vignette(o, 115);
        img(o, "logo", 340, 22, 600, 167, false, 255);
        rr(o, 286, 200, 708, 42, 10, 0xB8080C12);
        tsc(o, "Он уже пробил твой билет. Дойди до локомотива.", 640, 229, 24, DIM);
    }

    static void help(Game g, List<DrawCmd> o) {
        img(o, "bg_menu", 0, 0, W, H, false, 255);
        r(o, 0, 0, W, H, 0xC4050A12);
        snow(g, o, 30, 0, 0, W, H, 40f, 80);
        actor(o, "hero0", 150, 668, 315, HERO_RATIO, false, 255);
        vignette(o, 100);
        tsc(o, "КАК ИГРАТЬ", 640, 88, 48, GOLD);
        rr(o, 276, 116, 944, 486, 14, 0xC80D1118);
        rrs(o, 276, 116, 944, 486, 14, 0x88C8A05A, 2);
        String[] lines = {
            "Цель: дойти через вагоны до локомотива (вагон 1).",
            "Держишь палец справа — идёшь вперёд. Слева — назад.",
            "В коридоре 4 двери купе. Нажми дверь или кнопку ВОЙТИ.",
            "В купе дверь ВЫХОД справа, под полкой слева — укрытие.",
            "Между вагонами — курилка (сейф-зона и сохранение забега).",
            "Предмет рядом — ВЗЯТЬ. Враг рядом — УДАРИТЬ, БЛОК, УКЛОН.",
            "Контролёра убить нельзя: прячься под полку и не дыши.",
            "Закрытый переход: ключ всегда в одном из купе этого вагона.",
            "Смерть — не конец: рюкзак, журнал и правда сохраняются."
        };
        float y = 166;
        for (String s : lines) { ts(o, "•  " + s, 310, y, 23, TEXT); y += 46; }
    }

    static void journal(Game g, List<DrawCmd> o) {
        img(o, "bg_menu", 0, 0, W, H, false, 255);
        r(o, 0, 0, W, H, 0xD4050A12);
        vignette(o, 100);
        tsc(o, "ЖУРНАЛ ПРОВОДНИКА", 640, 76, 44, GOLD);
        tsc(o, "Твой билет из пяти обрывков одной жизни", 640, 112, 21, DIM);

        String[] shortNames = {"Ветеран", "Жена", "Дочь", "Машинист", "Свой труп"};
        for (int i = 0; i < 5; i++) {
            float bx = 40 + i * 244;
            boolean wDone = g.meta.scenarioWin[i];
            rr(o, bx, 134, 228, 56, 8, wDone ? 0xD81A2E20 : 0xD8121720);
            rrs(o, bx, 134, 228, 56, 8, wDone ? GREEN : 0x77C8A05A, 2);
            tsc(o, shortNames[i], bx + 114, 158, 19, TEXT);
            tsc(o, "память " + g.meta.truth[i] + "/5" + (wDone ? " · пройден" : ""), bx + 114, 180, 15, wDone ? GREEN : GOLD);
        }

        tsc(o, "Обрывков билета: " + g.meta.tickets + "    Забегов: " + g.meta.runs
            + "    Побед: " + g.meta.wins + "    Смертей: " + g.meta.deaths, 640, 224, 23, GOLD);
        if (g.meta.lastDeathWagon > 0)
            tsc(o, "Поезд помнит: твой рюкзак ждёт в стартовом вагоне (погиб у вагона " + g.meta.lastDeathWagon + ").", 640, 256, 18, TEAL);
        tsc(o, "Улучшения и навыки — за обрывки билета:", 640, 282, 18, DIM);
        if (g.msgT > 0) {
            rr(o, 290, 628, 950, 56, 10, 0xEB10151F);
            rrs(o, 290, 628, 950, 56, 10, GOLD, 1);
            tsc(o, g.message, 765, 663, 20, GOLD);
        }
    }

    static void intro(Game g, List<DrawCmd> o) {
        img(o, "bg_compartment", 0, 0, W, H, false, 255);
        r(o, 0, 0, W, H, 0x99050A12);
        glow(o, 185, 480, 130, 0xFFE9B0, 58);
        actor(o, "hero0", 185, 664, 330, HERO_RATIO, false, 255);
        vignette(o, 100);
        rr(o, 340, 76, 860, 464, 14, 0xDC0C1018);
        rrs(o, 340, 76, 860, 464, 14, g.sc().accent, 2);
        tsc(o, g.sc().title, 770, 132, 44, g.sc().accent);
        tsc(o, g.sc().hero, 770, 170, 22, DIM);
        wrap(o, g.sc().intro, 384, 224, 22, TEXT, 56, 33);
        tsc(o, "Старт: вагон " + g.startWagon + " из " + Game.WAGONS + ". Цель — локомотив, вагон 1.", 770, 474, 22, GOLD);
        String ks = (g.meta.chosenKeepsake >= 0 && !Game.KEEPSAKE_NAMES[g.meta.chosenKeepsake].equals(g.sc().startItem))
            ? " + " + Game.KEEPSAKE_NAMES[g.meta.chosenKeepsake] : "";
        tsc(o, "С собой: " + g.sc().startItem + ks, 770, 512, 20, DIM);
    }

    static void event(Game g, List<DrawCmd> o) {
        if (g.endingChoice || g.trueEnding) {
            img(o, "bg_locomotive", 0, 0, W, H, false, 255);
            r(o, 0, 0, W, H, 0x5504060A);
            snow(g, o, 35, 640, 60, 620, 320, 78f, 110);
        } else {
            r(o, 0, 0, W, H, 0xA804060A);
        }
        float slide = g.eventT > 0 ? (g.eventT / 0.35f) * 60f : 0f;
        rr(o, 290 + slide, 98, 930, 342, 14, PANEL);
        rrs(o, 290 + slide, 98, 930, 342, 14, g.sc().accent, 2);
        r(o, 306 + slide, 98, 898, 6, g.sc().accent);
        tsc(o, g.currentEvent.title, 755 + slide, 168, 40, g.sc().accent);
        wrap(o, g.currentEvent.text, 340 + slide, 232, 26, TEXT, 48, 38);
        glow(o, 150, 480, 125, 0xFFE9B0, 62);
        actor(o, "hero0", 150, 668, 336, HERO_RATIO, false, 255);
    }

    static void end(Game g, List<DrawCmd> o) {
        img(o, g.won ? "bg_locomotive" : "bg_menu", 0, 0, W, H, false, 255);
        r(o, 0, 0, W, H, 0xAA050A12);
        if (g.won) {
            glow(o, 185, 480, 130, 0xFFE9B0, 72);
            actor(o, "hero0", 185, 668, 345, HERO_RATIO, false, 255);
        } else {
            actor(o, "hero3", 170, 668, 258, HERO_RATIO, false, 240);
            glow(o, 1085, 445, 155, 0xFFBE5A, 92);
            actor(o, "conductor1", 1085, 668, 415, COND_RATIO, true, 245);
        }
        vignette(o, 110);
        // При поражении карточка ограничена x=300..900, чтобы никогда не залезать на Контролёра!
        float px0 = g.won ? 330f : 300f;
        float pw = g.won ? 840f : 610f;
        rr(o, px0, 74, pw, 468, 14, 0xDC0C1018);
        rrs(o, px0, 74, pw, 468, 14, g.won ? GOLD : RED, 2);
        tsc(o, g.endTitle, px0 + pw / 2f, 136, g.won ? 46 : 38, g.won ? GOLD : RED);
        wrap(o, g.endText, px0 + 36, 200, g.won ? 26 : 22, TEXT, g.won ? 44 : 33, 35);
        tsc(o, "Обрывков билета: +" + g.ticketsEarned + "   Всего: " + g.meta.tickets, px0 + pw / 2f, 476, 23, GOLD);
        tsc(o, "Журнал обновлён. Он по-прежнему собирает твой билет.", px0 + pw / 2f, 514, 18, DIM);
    }
}
