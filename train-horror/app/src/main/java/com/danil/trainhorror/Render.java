package com.danil.trainhorror;

import java.util.*;

// Полностью переработанная система отрисовки 1280x720 (1.0+12, #26–#44).
// Материалы Ночного Экспресса: полированное тёмное дерево, состаренная клёпаная латунь,
// пергамент билетов, тёплый янтарь фонаря и аварийный багрец.
// - Строго <= 3 видимых кнопок в игре (PLAY).
// - Ноль смещения кнопок (btnSlideY убран) — 100% совпадение рисунка и зоны касания (#27).
// - Прокручиваемый 8-дверный коридор (WORLD_W=2400) с 6 уникальными темами и тамбурами (#37, #38, #41).
// - Точная обрезка оконных эффектов через CLIP_PUSH/CLIP_POP (#36).
// - Полноценный взмах видимым оружием в руке у героя и у всех врагов/Контролёра (#32).
// - Полноразмерные прятки под полкой без уменьшения роста (#35) и конечная шкала дыхания (#34).
public class Render {
    public static final int W = 1280, H = 720;

    // Палитра материалов поезда (#28)
    static final int TEXT = 0xFFF8F1E1, DIM = 0xFFD9CBB2, RED = 0xFFFF6B5E, GREEN = 0xFF7FE692,
        GOLD = 0xFFFFD166, BRASS = 0xFFD2A24C, BRASS_BRIGHT = 0xFFFFE08A, BRASS_DARK = 0xFF5E421B,
        TEAL = 0xFF9FE4D6, ICE = 0xFFA8DCFF, PARCH = 0xF6EDE0C4, INK = 0xFF28180E, INK_BODY = 0xFF3A2416,
        WOOD_DARK = 0xF51A110B, WOOD_MID = 0xF62B1B11, WOOD_HI = 0xFA422A1A, WOOD_DIS = 0xE618120E,
        BTN_GOLD = 0xF6523514, BTN_GOLD_HI = 0xFA754D1D,
        BTN_ACT = 0xF6173B25, BTN_ACT_HI = 0xFA245A39,
        BTN_ATK = 0xF6601916, BTN_ATK_HI = 0xFA87231F;

    // Геометрия коридора и комнат
    static final float FLOOR_CORR = 636f, FLOOR_COMP = 640f, FLOOR_SMOKE = 640f;
    static final float DOOR_W_CORR = 138f, DOOR_TOP_CORR = 291f, DOOR_H_CORR = 345f;

    // Пропорции спрайтов и ригов
    static final int[] ENEMY_SPRITE = {2, 3, 1, 0, 4}; // 0 солдат, 1 жена, 2 дочь, 3 пассажир, 4 двойник
    static final float[][] ENEMY_RIG = {
        {164f, 248f, 52f, 143f, 78f, 6f, 12f}, // e0 passenger
        {102f, 196f, 54f, 121f, 51f, 6f, 10f}, // e1 daughter
        {156f, 256f, 48f, 145f, 73f, 6f, 12f}, // e2 soldier
        {176f, 268f, 50f, 144f, 91f, 7f, 16f}, // e3 bride/wife
        {132f, 252f, 47f, 143f, 63f, 6f, 12f}, // e4 older self
    };
    static final float[][] ENEMY_IDLE_LEGS = {
        {-18f, 16f}, {-9f, 9f}, {-21f, 19f}, {-12f, 11f}, {-20f, 18f},
    };
    // Измеренные пиксельные рамки окон для каждого фона (1280x720) — ноль вылета эффектов на шторы (#36)!
    static float[] windowRect(String bg) {
        if ("bg_comp_kid".equals(bg)) return new float[]{526f, 196f, 240f, 200f};
        if ("bg_comp_wedding".equals(bg)) return new float[]{525f, 200f, 227f, 217f};
        if ("bg_comp_military".equals(bg)) return new float[]{527f, 205f, 225f, 212f};
        if ("bg_comp_burnt".equals(bg)) return new float[]{605f, 200f, 243f, 195f};
        if ("bg_smoking".equals(bg)) return new float[]{510f, 225f, 258f, 182f};
        return new float[]{529f, 198f, 223f, 216f}; // bg_compartment (внутри штор)
    }

    static String safeText(String s) {
        if (s == null) return "";
        return s.replace("←", "<").replace("→", ">").replace("↔", "-")
                .replace("✓", "+").replace("✕", "x").replace("↑", "^").replace("×", "x");
    }

    // Единое преобразование мировых координат в экранные (учитывает прокрутку 8-дверного коридора!).
    public static float wx(Game g, float worldX) {
        return (g.comp < 0 && !g.smoking) ? (worldX - g.camX) : (worldX / 1000f * W);
    }

    public static class Btn {
        public String id, label;
        public float x, y, w, h;
        public boolean draw = true, disabled = false;
        public int style = 0; // 0=wood/brass, 1=gold, 2=crimson, 3=green, 4=compact brass
        public Btn(String i, String l, float x, float y, float w, float h) {
            id = i; label = l; this.x = x; this.y = y; this.w = w; this.h = h;
        }
        public Btn style(int s) { this.style = s; return this; }
        public Btn disabled(boolean d) { this.disabled = d; return this; }
        public boolean hit(float px, float py) { return px >= x && px <= x + w && py >= y && py <= y + h; }
    }

    // Организованное дерево меню (<= 2 нажатий до всего, #43) и строго <= 3 кнопок в игре (#2).
    public static List<Btn> buttons(Game g) {
        List<Btn> b = new ArrayList<>();
        if (g.state == Game.MENU) {
            // Чистое титульное меню: только главное.
            if (g.hasActiveRun) {
                b.add(new Btn("continue", "ПРОДОЛЖИТЬ", 430, 294, 420, 78).style(1));
                b.add(new Btn("start", "НОВЫЙ ЗАБЕГ", 430, 384, 420, 76));
                b.add(new Btn("journal", "ЖУРНАЛ", 430, 472, 420, 74));
                b.add(new Btn("open_settings", "НАСТРОЙКИ", 430, 558, 420, 74));
            } else {
                b.add(new Btn("start", "НОВЫЙ ЗАБЕГ", 430, 318, 420, 84).style(1));
                b.add(new Btn("journal", "ЖУРНАЛ", 430, 418, 420, 78));
                b.add(new Btn("open_settings", "НАСТРОЙКИ", 430, 512, 420, 78));
            }
        } else if (g.state == Game.SETTINGS) {
            b.add(new Btn("mute", g.meta.muted ? "ЗВУК: ВЫКЛ" : "ЗВУК: ВКЛ", 400, 200, 480, 72).style(g.meta.muted ? 2 : 3));
            b.add(new Btn("vibrate", g.meta.vibrate ? "ВИБРАЦИЯ: ВКЛ" : "ВИБРАЦИЯ: ВЫКЛ", 400, 286, 480, 72).style(g.meta.vibrate ? 3 : 2));
            b.add(new Btn("help", "КАК ИГРАТЬ", 400, 372, 480, 72));
            b.add(new Btn("audit", "САМОПРОВЕРКА (АУДИТ)", 400, 458, 480, 72).style(3));
            b.add(new Btn("back", "< НАЗАД", 460, 566, 360, 74));
        } else if (g.state == Game.HELP) {
            b.add(new Btn("back", "< НАЗАД", 40, 622, 260, 74));
        } else if (g.state == Game.JOURNAL) {
            String[] un = {"Фонарь дольше", "Тихие шаги", "Рюкзак больше", "Крепкие нервы"};
            for (int i = 0; i < 4; i++) {
                int lv = g.meta.upgrades[i];
                int cost = 5 + lv * 5;
                String lbl = lv >= 3 ? un[i] + " · МАКС" : un[i] + " " + lv + "/3 · " + cost;
                b.add(new Btn("up" + i, lbl, 40 + i * 304, 290, 288, 66)
                    .style(lv >= 3 ? 3 : 0).disabled(lv < 3 && g.meta.tickets < cost));
            }
            String[] vn = {"Слушать", "Запирать", "Дыхание", "Мел", "Баррикада"};
            for (int i = 0; i < 5; i++) {
                boolean own = g.meta.verbs[i];
                int cost = Game.VERB_COST[i];
                String lbl = own ? vn[i] + " (+)" : vn[i] + " · " + cost;
                b.add(new Btn("verb" + i, lbl, 40 + i * 248, 370, 232, 66)
                    .style(own ? 3 : 0).disabled(!own && g.meta.tickets < cost));
            }
            String ks = g.meta.chosenKeepsake < 0 ? "Памятная вещь: не выбрана"
                : "Вещь: " + Game.KEEPSAKE_NAMES[g.meta.chosenKeepsake] + " (" + Game.KEEPSAKE_BONUS[g.meta.chosenKeepsake] + ")";
            boolean anyKs = false;
            for (boolean k : g.meta.keepsake) if (k) anyKs = true;
            b.add(new Btn("keepsake", ks, 160, 452, 960, 64).style(anyKs ? 1 : 0).disabled(!anyKs));
            if (g.trueEndingUnlocked())
                b.add(new Btn("wagon0", "ВАГОН 0 — ИСТИННЫЙ ФИНАЛ", 320, 530, 640, 64).style(1));
            b.add(new Btn("back", "< НАЗАД", 40, 622, 260, 74));
        } else if (g.state == Game.INTRO) {
            b.add(new Btn("go", "ВОЙТИ В ПОЕЗД", 420, 568, 440, 86).style(1));
        } else if (g.state == Game.EVENT) {
            b.add(new Btn("ev0", g.currentEvent.a, 290, 452, 940, 72).style(1));
            b.add(new Btn("ev1", g.currentEvent.b, 290, 534, 940, 72));
            if (g.endingChoice) {
                String lbl2 = g.trueEnding ? "Разорвать расписание" : "Остаться в поезде навсегда";
                b.add(new Btn("ev2", lbl2, 290, 616, 940, 68).style(2));
            }
        } else if (g.state == Game.DIALOGUE) {
            Game.Wagon w = g.cur();
            boolean hasNpc = w != null && g.activeNpcComp >= 0 && g.activeNpcComp < Game.COMPS && w.npcIdx[g.activeNpcComp] >= 0;
            if (hasNpc) {
                Content.NpcDef npc = Content.SCENARIO_NPCS[g.scenario][w.npcIdx[g.activeNpcComp]];
                boolean traded = w.npcTraded[g.activeNpcComp];
                boolean hasGive = "food".equals(npc.tradeGiveKind) ? g.food > 0 : g.batteries > 0;
                b.add(new Btn("npc_ask", g.dialogueAskedHint ? "СПРОСИТЬ ЕЩЁ" : "СПРОСИТЬ О ВАГОНЕ", 356, 466, 824, 68).style(1));
                b.add(new Btn("npc_trade", traded ? "ОБМЕН ВЫПОЛНЕН" : npc.tradeOffer, 356, 544, 824, 68)
                    .style(traded ? 3 : 0).disabled(traded || !hasGive));
                b.add(new Btn("npc_leave", "УЙТИ", 356, 622, 824, 64));
            } else {
                b.add(new Btn("npc_leave", "УЙТИ", 470, 580, 340, 76).style(1));
            }
        } else if (g.state == Game.END) {
            b.add(new Btn("retry", "ЗАНОВО", 300, 568, 320, 84).style(1));
            b.add(new Btn("menu", "В МЕНЮ", 660, 568, 320, 84));
        } else if (g.state == Game.PAUSE) {
            // Аккуратная пауза: 5 понятных крупных пунктов (вместо таблицы из 14 кнопок #43).
            b.add(new Btn("resume", "ПРОДОЛЖИТЬ", 380, 174, 520, 74).style(1));
            boolean urgent = g.bleeding || g.hp < 40f || g.limp;
            b.add(new Btn("open_backpack", urgent ? "РЮКЗАК (!) · ЛЕЧЕНИЕ" : "РЮКЗАК И НАВЫКИ", 380, 260, 520, 72).style(urgent ? 2 : 0));
            b.add(new Btn("journal", "ЖУРНАЛ И УРОКИ", 380, 344, 520, 70));
            b.add(new Btn("open_settings", "НАСТРОЙКИ", 380, 426, 520, 70));
            b.add(new Btn("menu", "ВЫЙТИ В МЕНЮ", 380, 514, 520, 72).style(2));
        } else if (g.state == Game.BACKPACK) {
            b.add(new Btn("food", "ЕДА (" + g.food + ") · +ЗД и сытость", 148, 178, 480, 72).disabled(g.food <= 0));
            b.add(new Btn("med", "ЛЕКАРСТВО (" + g.med + ") · кровь/травмы", 148, 264, 480, 72).disabled(g.med <= 0));
            b.add(new Btn("battery", "БАТАРЕЙКА (" + g.batteries + ") · +65%", 148, 350, 480, 72)
                .style(g.battery < 25f && g.batteries > 0 ? 1 : 0).disabled(g.batteries <= 0 || g.battery >= 95f));
            b.add(new Btn("tool", g.toolUseLabel(), 148, 436, 480, 72).style(!g.tool.isEmpty() ? 1 : 0).disabled(g.tool.isEmpty()));
            b.add(new Btn("listen", "СЛУШАТЬ ЗА СТЕНОЙ", 662, 178, 470, 72).style(g.listenT > 0 ? 3 : 0).disabled(!g.meta.verbs[0]));
            b.add(new Btn("lock", g.doorLocked ? "ОТКРЫТЬ ДВЕРЬ КУПЕ" : "ЗАПЕРЕТЬ ДВЕРЬ КУПЕ", 662, 264, 470, 72)
                .style(g.doorLocked ? 3 : 0).disabled(g.comp < 0 || (!g.meta.verbs[1] && !"belt".equals(g.tool))));
            b.add(new Btn("barricade", g.barricaded ? "БАРРИКАДА СТОИТ" : "ПОСТАВИТЬ БАРРИКАДУ", 662, 350, 470, 72)
                .style(g.barricaded ? 3 : 0).disabled(g.comp < 0 || !g.meta.verbs[4] || (!g.barricaded && g.food <= 0 && g.weaponDur <= 0)));
            b.add(new Btn("back", "< НАЗАД", 460, 558, 360, 74).style(1));
        } else if (g.state == Game.NOTE) {
            b.add(new Btn("close_note", "СВЕРНУТЬ", 470, 608, 340, 78).style(1));
        } else if (g.state == Game.PLAY) {
            // СТРОГО 3 КНОПКИ В ИГРЕ (никогда не больше!):
            b.add(new Btn("pause", "ПАУЗА", 1076, 8, 190, 54).style(g.bleeding || g.hp < 35f ? 2 : 4));
            b.add(new Btn("sec", g.secButtonLabel(), 648, 584, 262, 118)
                .style(g.secButtonStyle()).disabled(g.secButtonDisabled()));
            b.add(new Btn("action", g.mainActionLabel(), 924, 576, 342, 126)
                .style(g.mainActionStyle()).disabled(!g.mainActionAvailable()));
        }
        return b;
    }

    // ---------- Примитивы и материалы поезда ----------
    static void r(List<DrawCmd> o, float x, float y, float w, float h, int c) { o.add(DrawCmd.rect(x, y, w, h, c)); }
    static void rr(List<DrawCmd> o, float x, float y, float w, float h, float rad, int c) { o.add(DrawCmd.roundRect(x, y, w, h, rad, c)); }
    static void rrs(List<DrawCmd> o, float x, float y, float w, float h, float rad, int c, int sw) { o.add(DrawCmd.roundRectStroke(x, y, w, h, rad, c, sw)); }
    static void t(List<DrawCmd> o, String s, float x, float y, int size, int c) { o.add(DrawCmd.text(safeText(s), x, y, size, c, false, false)); }
    static void tb(List<DrawCmd> o, String s, float x, float y, int size, int c) { o.add(DrawCmd.text(safeText(s), x, y, size, c, true, false)); }
    static void tc(List<DrawCmd> o, String s, float x, float y, int size, int c) { o.add(DrawCmd.text(safeText(s), x, y, size, c, true, true)); }
    static void tser(List<DrawCmd> o, String s, float x, float y, int size, int c, boolean center) {
        s = safeText(s);
        int a = (c >>> 24) & 0xFF;
        o.add(DrawCmd.textSerif(s, x + 2, y + 3, size, ((a * 4 / 5) << 24), true, center));
        o.add(DrawCmd.textSerif(s, x, y, size, c, true, center));
    }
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
    static void imgRot(List<DrawCmd> o, String name, float x, float y, float w, float h, boolean flip, int alpha, float rotDeg, float pivX, float pivY) {
        o.add(DrawCmd.imageXform(name, x, y, w, h, flip, alpha, rotDeg, pivX, pivY));
    }
    static void wrap(List<DrawCmd> o, String s, float x, float y, int size, int c, int maxChars, float lh) {
        wrapRaw(o, s, x, y, size, c, maxChars, lh, true, false);
    }
    static void wrapInk(List<DrawCmd> o, String s, float x, float y, int size, int c, int maxChars, float lh) {
        wrapRaw(o, s, x, y, size, c, maxChars, lh, false, true);
    }
    static void wrapRaw(List<DrawCmd> o, String s, float x, float y, int size, int c, int maxChars, float lh, boolean shadow, boolean serif) {
        if (s == null) return;
        for (String para : s.split("\n")) {
            StringBuilder line = new StringBuilder();
            for (String word : para.split(" ")) {
                if (line.length() > 0 && line.length() + 1 + word.length() > maxChars) {
                    String ls = safeText(line.toString());
                    if (serif) o.add(DrawCmd.textSerif(ls, x, y, size, c, false, false));
                    else if (shadow) ts(o, ls, x, y, size, c);
                    else t(o, ls, x, y, size, c);
                    y += lh; line = new StringBuilder();
                }
                if (line.length() > 0) line.append(' ');
                line.append(word);
            }
            if (line.length() > 0) {
                String ls = safeText(line.toString());
                if (serif) o.add(DrawCmd.textSerif(ls, x, y, size, c, false, false));
                else if (shadow) ts(o, ls, x, y, size, c);
                else t(o, ls, x, y, size, c);
            }
            y += lh;
        }
    }
    static int fitFont(String s, float maxW, int maxSz, int minSz) {
        if (s == null || s.isEmpty()) return maxSz;
        int len = safeText(s).length();
        int est = (int) (maxW / Math.max(1f, len * 0.68f));
        return Math.max(minSz, Math.min(maxSz, est));
    }
    static void drawWoodPanel(List<DrawCmd> o, float x, float y, float w, float h, float rad, int border) {
        rr(o, x + 3, y + 6, w, h, rad, 0xAA000000);
        rr(o, x, y, w, h, rad, WOOD_DARK);
        rr(o, x + 4, y + 4, w - 8, h - 8, Math.max(2f, rad - 3f), WOOD_MID);
        rrs(o, x, y, w, h, rad, border, 3);
        rrs(o, x + 5, y + 5, w - 10, h - 10, Math.max(2f, rad - 4f), 0x66D2A24C, 1);
        // Латунные заклёпки по углам
        float rv = 11f;
        for (float rx : new float[]{x + rv, x + w - rv}) {
            for (float ry : new float[]{y + rv, y + h - rv}) {
                o.add(DrawCmd.circle(rx, ry, 3.2f, BRASS_DARK));
                o.add(DrawCmd.circle(rx - 0.6f, ry - 0.6f, 1.9f, BRASS_BRIGHT));
            }
        }
    }
    static void glow(List<DrawCmd> o, float x, float y, float rad, int rgb, int alpha) {
        if (alpha <= 1) return;
        int steps = 7;
        int maxStepA = Math.max(2, alpha / 3);
        for (int i = steps; i >= 1; i--) {
            float t = i / (float) steps;
            int a = Math.max(1, (int) (maxStepA * (1.0f - t * 0.72f)));
            o.add(DrawCmd.circle(x, y, rad * t, (a << 24) | (rgb & 0xFFFFFF)));
        }
    }
    static void vignette(List<DrawCmd> o, int strength) { vignetteTint(o, strength, 0x000000); }
    static void vignetteTint(List<DrawCmd> o, int strength, int rgb) {
        if (strength <= 1) return;
        for (int i = 0; i < 5; i++) {
            int a = strength * (5 - i) / 5;
            int col = (a << 24) | (rgb & 0xFFFFFF);
            r(o, 0, i * 16, W, 16, col);
            r(o, 0, H - (i + 1) * 16, W, 16, col);
            r(o, i * 22, 0, 22, H, col);
            r(o, W - (i + 1) * 22, 0, 22, H, col);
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
    static void passingPoles(Game g, List<DrawCmd> o, float x0, float y0, float w, float h) {
        float speed = 290f;
        for (int i = 0; i < 2; i++) {
            float off = ((w + 180f) - ((g.time * speed + i * (w + 180f) * 0.5f) % (w + 180f)));
            float px = x0 + off - 90f;
            r(o, px, y0, 5, h, 0x8810141E);
            r(o, px - 8, y0 + 24, 20, 3, 0x7710141E);
        }
        float sig = (g.time * 0.22f) % 1f;
        if (sig < 0.28f) {
            float sxp = x0 + w * (1f - sig / 0.28f);
            float syp = y0 + h * 0.68f;
            glow(o, sxp, syp, 22, 0xFF4236, 95);
            o.add(DrawCmd.circle(sxp, syp, 3.5f, 0xEEFF8878));
        }
    }

    // ---------- Скелетные риги (руки с оружием, ноги, шарф, тени) ----------
    static void drawRigPart(List<DrawCmd> o, String name, float px0, float py0, float pw, float ph,
                            float refW, float refH, float cx, float topY, float drawW, float drawH,
                            boolean flip, int alpha, float rotDeg, float pivX, float pivY) {
        float sx0 = flip ? (refW - px0 - pw) : px0;
        float spx = flip ? (refW - pivX) : pivX;
        float left = cx - drawW / 2f;
        float x = left + (sx0 / refW) * drawW;
        float y = topY + (py0 / refH) * drawH;
        float w = (pw / refW) * drawW;
        float h = (ph / refH) * drawH;
        float pScreenX = left + (spx / refW) * drawW;
        float pScreenY = topY + (pivY / refH) * drawH;
        float ang = flip ? -rotDeg : rotDeg;
        if (Math.abs(ang) > 0.1f) imgRot(o, name, x, y, w, h, flip, alpha, ang, pScreenX, pScreenY);
        else img(o, name, x, y, w, h, flip, alpha);
    }
    static void drawShadow(List<DrawCmd> o, float cx, float floorY, float w, int alpha) {
        if (alpha > 30) o.add(DrawCmd.ellipse(cx, floorY - 2, w * 0.44f, 11f, ((alpha * 165 / 255) << 24)));
    }
    static int blendRgb(int a, int b, float t) {
        int ar = (a >> 16) & 255, ag = (a >> 8) & 255, ab = a & 255;
        int br = (b >> 16) & 255, bg = (b >> 8) & 255, bb = b & 255;
        return (((int) (ar + (br - ar) * t)) << 16) | (((int) (ag + (bg - ag) * t)) << 8) | (int) (ab + (bb - ab) * t);
    }
    static String heroWeaponSprite(Game g) {
        if (g.gun && g.ammo > 0 && g.combatActive() && g.nearestEnemyDist() > 185f) return "wpn_gun";
        if ("Труба".equals(g.weapon)) return "wpn_pipe";
        if ("Топор".equals(g.weapon)) return "wpn_axe";
        if ("Нож".equals(g.weapon)) return "wpn_knife";
        if ("Гаечный ключ".equals(g.weapon)) return "wpn_wrench";
        if ("Штанга".equals(g.weapon)) return "wpn_rod";
        if ("Осколок".equals(g.weapon) || "glass".equals(g.tool)) return "wpn_glass";
        if (g.gun && g.ammo > 0) return "wpn_gun";
        return "wpn_fist";
    }
    static float[] weaponDrawSize(String wpn) {
        if ("wpn_rod".equals(wpn)) return new float[]{116f, 22f};
        if ("wpn_pipe".equals(wpn)) return new float[]{108f, 25f};
        if ("wpn_axe".equals(wpn)) return new float[]{112f, 54f};
        if ("wpn_wrench".equals(wpn)) return new float[]{102f, 38f};
        if ("wpn_knife".equals(wpn)) return new float[]{82f, 25f};
        if ("wpn_glass".equals(wpn)) return new float[]{70f, 32f};
        if ("wpn_gun".equals(wpn)) return new float[]{64f, 40f};
        return new float[]{60f, 30f}; // fist
    }

    // Отрисовка шарнирной руки + оружия вокруг плеча (единый расчёт для героя, 5 монстров и Контролёра #32).
    static void drawSwingArm(List<DrawCmd> o, String armSprite, String wpnSprite,
                             float shoulderX, float shoulderY, float armW, float armH,
                             float armAngleDeg, boolean flip, int alpha, boolean showWeapon) {
        float dirSign = flip ? -1f : 1f;
        float pivX = shoulderX;
        float pivY = shoulderY;
        float drawX = flip ? (pivX - armW + armW * 0.12f) : (pivX - armW * 0.12f);
        float drawY = pivY - armH * 0.5f;
        float ang = flip ? -armAngleDeg : armAngleDeg;
        imgRot(o, armSprite, drawX, drawY, armW, armH, flip, alpha, ang, pivX, pivY);
        if (showWeapon && wpnSprite != null && !wpnSprite.isEmpty()) {
            float[] ws = weaponDrawSize(wpnSprite);
            float rad = (float) Math.toRadians(armAngleDeg);
            float reach = armW * 0.72f;
            float handX = pivX + dirSign * (float) Math.cos(rad) * reach;
            float handY = pivY + (float) Math.sin(rad) * reach;
            float wAng = flip ? -(armAngleDeg + 8f) : (armAngleDeg + 8f);
            float wx0 = flip ? (handX - ws[0] + ws[0] * 0.16f) : (handX - ws[0] * 0.16f);
            float wy0 = handY - ws[1] * 0.5f;
            imgRot(o, wpnSprite, wx0, wy0, ws[0], ws[1], flip, alpha, wAng, handX, handY);
        }
    }

    // 5 уникальных биомеханических стилей монстров.
    // Возвращает {yOffPx, torsoRot, headRot, legFRot, legBRot, lungeXPx, scaleX, scaleY, alpha, extraTilt, armAngle}
    static float[] enemyPose(int scenario, int animState, float time, float walkPhase, float stateT) {
        float yOff = 0f, torsoRot = 0f, headRot = 0f, legF = 0f, legB = 0f;
        float lungeX = 0f, scaleX = 1f, scaleY = 1f, alpha = 255f, extraTilt = 0f, armAng = 42f;
        float cyc = walkPhase * (float) (Math.PI * 2.0);
        float s = (float) Math.sin(cyc), cs = (float) Math.cos(cyc);

        if (animState == Game.E_WALK || animState == Game.E_SEARCH) {
            float spdMul = animState == Game.E_SEARCH ? 0.65f : 1.0f;
            armAng = 32f - 28f * s * spdMul;
            switch (scenario) {
                case 0: legF = 18f * s * spdMul; legB = -18f * s * spdMul; torsoRot = 5f + 3f * Math.abs(s); headRot = -2f * s; yOff = -Math.abs(s) * 5f; armAng = 14f - 22f * s; break;
                case 1: legF = 8f * s * spdMul; legB = -6f * cs * spdMul; torsoRot = 4f + 5f * (float) Math.sin(time * 2.2f); headRot = 14f + 7f * (float) Math.sin(time * 1.9f); yOff = -4f - 5f * (float) Math.sin(time * 2.4f); extraTilt = 3f * (float) Math.sin(time * 1.7f); armAng = -8f + 12f * (float) Math.sin(time * 2.5f); break;
                case 2: legF = 24f * s * spdMul; legB = -24f * s * spdMul; yOff = -Math.abs(s) * 18f; torsoRot = 8f * cs; headRot = (Math.sin(time * 3.1f) > 0.35 ? 26f : -22f); armAng = -18f + 36f * cs; break;
                case 3: legF = 19f * s * spdMul; legB = -7f * Math.max(0f, -s) * spdMul; torsoRot = 12f + 7f * Math.max(0f, s); headRot = -6f + 5f * s; yOff = Math.max(0f, s) * 8f - 4f; armAng = 56f - 22f * s; break;
                default: legF = 14f * s * spdMul; legB = -14f * s * spdMul; torsoRot = 2f * s; headRot = -3f * (float) Math.sin(time * 1.3f); yOff = -Math.abs(s) * 2.5f; armAng = 24f - 18f * s; break;
            }
        } else if (animState == Game.E_IDLE) {
            float br = (float) Math.sin(time * (scenario == 2 ? 3.2f : 1.9f));
            scaleY = 1f + 0.022f * br;
            torsoRot = scenario == 3 ? 8f + 2f * br : (scenario == 1 ? 3f * br : 1.5f * br);
            headRot = scenario == 2 ? 20f * (br > 0.3f ? 1f : -0.6f) : (scenario == 1 ? 14f + 4f * br : -3f * br);
            armAng = (scenario == 1 ? 8f : (scenario == 0 ? 18f : 48f)) + 5f * br;
        } else if (animState == Game.E_ALERT) {
            float p = 1f - Math.max(0f, Math.min(1f, stateT / 0.35f));
            float j = (float) Math.sin(p * Math.PI);
            yOff = -12f * j; torsoRot = -8f * j; headRot = (scenario == 2 ? 28f : 14f) * j;
            armAng = -40f * j;
        } else if (animState == Game.E_WINDUP) {
            // Замах читается мгновенно: рука с оружием отводится ВЫСОКО ЗА ПЛЕЧО (-132°)!
            float p = 1f - Math.max(0f, Math.min(1f, stateT / 0.72f));
            float trem = (float) Math.sin(time * 36f) * 3f;
            torsoRot = -24f * p + trem; headRot = -12f * p; legF = -12f * p; legB = 14f * p;
            lungeX = -22f * p; yOff = 6f * p; scaleX = 1f + 0.05f * p; scaleY = 1f - 0.05f * p;
            armAng = -132f * p + 12f * (1f - p) + trem;
        } else if (animState == Game.E_STRIKE) {
            // Реальный мощный взмах рукой и оружием через дугу -132° -> +16°!
            float p = 1f - Math.max(0f, Math.min(1f, stateT / 0.28f));
            float snap = (float) Math.sin(Math.min(1f, p * 1.45f) * Math.PI * 0.5f);
            torsoRot = 28f * snap; headRot = 10f * snap; legF = 20f * snap; legB = -20f * snap;
            lungeX = (scenario == 0 ? 52f : (scenario == 4 ? 46f : 38f)) * snap;
            armAng = -132f + 148f * snap;
        } else if (animState == Game.E_MISS) {
            float p = Math.max(0f, Math.min(1f, stateT / 0.45f));
            torsoRot = 22f * p; headRot = 12f * p; lungeX = 18f * p; yOff = 6f * p; armAng = 68f * p;
        } else if (animState == Game.E_STAGGER) {
            float p = Math.max(0f, Math.min(1f, stateT / 0.42f));
            torsoRot = -30f * p; headRot = -20f * p; legF = -14f * p; lungeX = -24f * p; armAng = -72f * p;
        } else if (animState == Game.E_APPEAR) {
            float p = Math.max(0f, Math.min(1f, (0.65f - stateT) / 0.65f));
            alpha = 24f + 231f * p; yOff = 18f * (1f - p); torsoRot = -10f * (1f - p); scaleY = 0.86f + 0.14f * p; armAng = 62f;
        } else if (animState == Game.E_DEATH) {
            float p = 1f - Math.max(0f, Math.min(1f, stateT / 0.85f));
            torsoRot = -56f * Math.min(1f, p * 1.25f); headRot = -22f * p; legF = 28f * p; legB = -18f * p;
            yOff = 48f * p * p; alpha = 255f * (1f - Math.max(0f, (p - 0.42f) / 0.58f)); scaleY = 1f - 0.24f * p;
            armAng = 88f * p;
        }
        return new float[]{yOff, torsoRot, headRot, legF, legB, lungeX, scaleX, scaleY, alpha, extraTilt, armAng};
    }

    static void drawEnemyRig(List<DrawCmd> o, int scenario, int animState, float cx, float floorY,
                             float baseH, boolean flip, float time, float walkPhase, float stateT, float alphaMul) {
        float mb = (animState == Game.E_WALK || animState == Game.E_SEARCH || animState == Game.E_WINDUP || animState == Game.E_STRIKE) ? 1f : 0f;
        drawEnemyRig(o, scenario, animState, cx, floorY, baseH, flip, time, walkPhase, stateT, alphaMul, mb, false);
    }

    static void drawEnemyRig(List<DrawCmd> o, int scenario, int animState, float cx, float floorY,
                             float baseH, boolean flip, float time, float walkPhase, float stateT, float alphaMul, float moveBlend, boolean guarding) {
        int si = ENEMY_SPRITE[Math.max(0, Math.min(4, scenario))];
        float[] sp = ENEMY_RIG[si];
        float refW = sp[0], refH = sp[1], neck = sp[2], hip = sp[3], split = sp[4], ov = sp[5], legOv = sp[6];
        float[] pose = enemyPose(scenario, animState, time, walkPhase, stateT);
        float yOff = pose[0], torsoRot = pose[1], headRot = pose[2], legF = pose[3], legB = pose[4];
        float lungeX = pose[5], scaleX = pose[6], scaleY = pose[7], alpha = pose[8] * alphaMul, extraTilt = pose[9], armAng = pose[10];
        if (guarding && animState != Game.E_WINDUP && animState != Game.E_STRIKE) armAng = -38f;
        int a = Math.max(0, Math.min(255, (int) alpha));
        if (a <= 2) return;

        float mb = Math.max(0f, Math.min(1f, moveBlend));
        boolean inCombatPose = (animState == Game.E_WINDUP || animState == Game.E_STRIKE || animState == Game.E_STAGGER || animState == Game.E_DEATH || animState == Game.E_MISS);
        if (!inCombatPose) {
            legB = ENEMY_IDLE_LEGS[si][0] * (1f - mb) + legB * mb;
            legF = ENEMY_IDLE_LEGS[si][1] * (1f - mb) + legF * mb;
            yOff += 3f * (1f - mb);
        }

        float drawH = baseH * scaleY;
        float drawW = baseH * (refW / refH) * scaleX;
        float dirSign = flip ? -1f : 1f;
        float rx = Math.max(40f, Math.min(W - 40f, cx + dirSign * lungeX));
        float topY = floorY - drawH + yOff;
        String pfx = "rig_e" + si + "_";

        drawShadow(o, rx, floorY, drawW, a);
        drawRigPart(o, pfx + "leg_b", 0, hip - ov, split + legOv, refH - (hip - ov),
            refW, refH, rx, topY, drawW, drawH, flip, a, legB, split * 0.55f, hip);
        drawRigPart(o, pfx + "leg_f", split - legOv, hip - ov, refW - (split - legOv), refH - (hip - ov),
            refW, refH, rx, topY, drawW, drawH, flip, a, legF, split + (refW - split) * 0.45f, hip);
        drawRigPart(o, pfx + "torso", 0, neck - ov, refW, (hip + ov) - (neck - ov),
            refW, refH, rx, topY, drawW, drawH, flip, a, torsoRot + extraTilt, refW * 0.5f, hip);

        float torsoRad = (float) Math.toRadians(torsoRot + extraTilt);
        float spineLen = ((hip - neck) / refH) * drawH;
        float hxOff = (float) Math.sin(torsoRad) * spineLen * dirSign;
        float hyOff = (1f - (float) Math.cos(torsoRad)) * spineLen;
        drawRigPart(o, pfx + "head", 0, 0, refW, neck + ov,
            refW, refH, rx + hxOff, topY + hyOff, drawW, drawH, flip, a, torsoRot * 0.6f + headRot, refW * 0.5f, neck);

        // Артикулированная боевая рука/оружие монстра — ТОЛЬКО в атаке/блоке (в покое остаются родные рисованные руки #32)!
        if (animState == Game.E_WINDUP || animState == Game.E_STRIKE || animState == Game.E_MISS || guarding) {
            float shLocalX = drawW * 0.06f;
            float shLocalY = -(spineLen * 0.70f);
            float cT = (float) Math.cos(torsoRad), sT = (float) Math.sin(torsoRad);
            float shX = rx + dirSign * (shLocalX * cT - shLocalY * sT);
            float shY = topY + (hip / refH) * drawH + (shLocalX * sT + shLocalY * cT);
            drawSwingArm(o, pfx + "arm", null, shX, shY, drawW * 0.40f, drawH * 0.082f, torsoRot * 0.45f + armAng, flip, a, false);
        }
        // Полоска скорости при самом ударе врага
        if (animState == Game.E_STRIKE) {
            float sx0 = rx + dirSign * 42f;
            float sy0 = topY + (hip / refH) * drawH - spineLen * 0.65f;
            for (int k = 0; k < 4; k++) {
                double a0 = -1.2 + k * 0.55, a1 = a0 + 0.55;
                o.add(DrawCmd.line(sx0 + dirSign * (float) (Math.cos(a0) * 76), sy0 + (float) (Math.sin(a0) * 72),
                    sx0 + dirSign * (float) (Math.cos(a1) * 76), sy0 + (float) (Math.sin(a1) * 72), 0xBBFF5244, 7 - k));
            }
        }
    }

    static void drawConductorRig(List<DrawCmd> o, float cx, float floorY, float baseH, boolean flip,
                                 float time, float walkPhase, int mState, float stateT, int alpha, int auraRgb) {
        float mb = (mState == Game.M_ENTER || mState == Game.M_STALK || mState == Game.M_LEAVE) ? 1f : 0f;
        drawConductorRig(o, cx, floorY, baseH, flip, time, walkPhase, mState, stateT, alpha, auraRgb, mb);
    }

    static void drawConductorRig(List<DrawCmd> o, float cx, float floorY, float baseH, boolean flip,
                                 float time, float walkPhase, int mState, float stateT, int alpha, int auraRgb, float moveBlend) {
        if (alpha <= 2) return;
        float refW = 162f, refH = 292f, neck = 52f, hip = 163f, split = 77f, ov = 7f, legOv = 12f;
        float s = (float) Math.sin(walkPhase * Math.PI * 2.0);
        float legF = 0f, legB = 0f, torsoRot = 0f, headRot = 0f, yOff = 0f, lanternTilt = 0f, armAng = 52f;
        float br = (float) Math.sin(time * 1.9f);
        float mb = Math.max(0f, Math.min(1f, moveBlend));

        if (mState == Game.M_ENTER || mState == Game.M_STALK || mState == Game.M_LEAVE) {
            legF = 16f * s * mb + 19f * (1f - mb); legB = -16f * s * mb + (-21f) * (1f - mb);
            torsoRot = (5f + 2f * s) * mb + 1.4f * br * (1f - mb);
            headRot = -2f * s * mb - 2.0f * br * (1f - mb);
            yOff = -Math.abs(s) * 4f * mb + 4f * (1f - mb);
            lanternTilt = -12f * s * mb + (float) Math.sin(time * 2.4f) * 6f;
            armAng = 42f - 18f * s * mb;
        } else if (mState == Game.M_SEARCH) {
            float look = (float) Math.sin(time * 2.5f);
            torsoRot = 24f + 4f * look; headRot = 14f + 8f * look; legB = -16f; legF = 14f;
            yOff = 18f; lanternTilt = -28f + 12f * look; armAng = 14f + 8f * look;
        } else if (mState == Game.M_WINDUP) {
            float p = 1f - Math.max(0f, Math.min(1f, stateT / 1.10f));
            torsoRot = -20f * p + (float) Math.sin(time * 32f) * 2f; headRot = -10f * p;
            legF = -10f * p; legB = 12f * p; lanternTilt = -32f * p; yOff = -6f * p;
            armAng = -130f * p + 20f * (1f - p);
        } else if (mState == Game.M_PUNCH) {
            torsoRot = 28f; headRot = 12f; legF = 18f; legB = -18f; lanternTilt = 26f;
            armAng = 24f;
        } else {
            legB = -21f; legF = 19f; yOff = 4f + br * 2.5f; torsoRot = 1.6f * br; headRot = -2.2f * br;
            lanternTilt = (float) Math.sin(time * 2.0f) * 10f; armAng = 62f + 4f * br;
        }

        float drawH = baseH * (1f + 0.015f * br);
        float drawW = baseH * (refW / refH);
        float rx = Math.max(40f, Math.min(W - 40f, cx));
        float topY = floorY - drawH + yOff;
        float dirSign = flip ? -1f : 1f;

        drawShadow(o, rx, floorY, drawW, alpha);
        drawRigPart(o, "rig_cond_leg_b", 0, hip - ov, split + legOv, refH - (hip - ov),
            refW, refH, rx, topY, drawW, drawH, flip, alpha, legB, split * 0.52f, hip);
        drawRigPart(o, "rig_cond_leg_f", split - legOv, hip - ov, refW - (split - legOv), refH - (hip - ov),
            refW, refH, rx, topY, drawW, drawH, flip, alpha, legF, split + (refW - split) * 0.48f, hip);
        drawRigPart(o, "rig_cond_torso", 0, neck - ov, refW, (hip + ov) - (neck - ov),
            refW, refH, rx, topY, drawW, drawH, flip, alpha, torsoRot, refW * 0.5f, hip);

        float torsoRad = (float) Math.toRadians(torsoRot);
        float cT = (float) Math.cos(torsoRad), sT = (float) Math.sin(torsoRad);
        float spineLen = ((hip - neck) / refH) * drawH;
        drawRigPart(o, "rig_cond_head", 0, 0, refW, neck + ov,
            refW, refH, rx + sT * spineLen * dirSign, topY + (1f - cT) * spineLen, drawW, drawH, flip, alpha, torsoRot * 0.5f + headRot, refW * 0.5f, neck);

        // Рука с тяжёлым латунным компостером — ТОЛЬКО в замахе/ударе!
        if (mState == Game.M_WINDUP || mState == Game.M_PUNCH) {
            float shX = rx + dirSign * (drawW * 0.06f * cT + spineLen * 0.70f * sT);
            float shY = topY + (hip / refH) * drawH + (drawW * 0.06f * sT - spineLen * 0.70f * cT);
            drawSwingArm(o, "rig_cond_arm", null, shX, shY, drawW * 0.42f, drawH * 0.082f, torsoRot * 0.4f + armAng, flip, alpha, false);
        }

        // Фонарь Контролёра на кисти
        float handLocalX = ((144f - refW * 0.5f) / refW) * drawW;
        float handLocalY = ((90f - hip) / refH) * drawH;
        float rotHandX = rx + dirSign * (handLocalX * cT - handLocalY * sT);
        float rotHandY = topY + (hip / refH) * drawH + (handLocalX * sT + handLocalY * cT);
        float lanW = (36f / refW) * drawW, lanH = (60f / refH) * drawH;
        float lanAng = flip ? -(torsoRot * 0.2f + lanternTilt) : (torsoRot * 0.2f + lanternTilt);
        int warmLan = mState == Game.M_WINDUP ? 0xFF5A42 : blendRgb(0xFFBE5A, auraRgb, 0.25f);
        glow(o, rotHandX, rotHandY + lanH * 0.42f, mState == Game.M_WINDUP ? 132 : 96, warmLan, mState == Game.M_WINDUP ? 138 : 88);
        imgRot(o, "rig_cond_lantern", rotHandX - lanW * 0.5f, rotHandY - lanH * 0.08f, lanW, lanH, flip, alpha, lanAng, rotHandX, rotHandY);
    }

    static void drawHeroRig(List<DrawCmd> o, float cx, float floorY, float baseH, boolean flip,
                            float time, float walkT, boolean moving, float squash, float leanDeg,
                            float headRot, float scarfWave, int alpha, boolean deadPose) {
        drawHeroRig(o, cx, floorY, baseH, flip, time, walkT, moving ? 1f : 0f, squash, leanDeg, headRot, scarfWave, alpha, deadPose, false, 36f, null);
    }

    static void drawHeroRig(List<DrawCmd> o, float cx, float floorY, float baseH, boolean flip,
                            float time, float walkT, float moveBlend, float squash, float leanDeg,
                            float headRot, float scarfWave, int alpha, boolean deadPose, boolean limping,
                            float armAngleDeg, String weaponSprite) {
        if (alpha <= 2) return;
        float refW = 136f, refH = 211f, neck = 50f, hip = 130f, split = 62f, ov = 6f, legOv = 10f;
        float mb = Math.max(0f, Math.min(1f, moveBlend));
        float s = (float) Math.sin(walkT * Math.PI * 2.0);
        float br = (float) Math.sin(time * 2.2f);
        float weightShift = (1f - mb) * (float) Math.sin(time * 0.85f) * 1.8f;

        float legF = limping ? (20f * s * mb) : (21f * s * mb + 18f * (1f - mb));
        float legB = limping ? (-8f * Math.max(0f, -s) * mb) : (-21f * s * mb + (-18f) * (1f - mb));
        float bob = (Math.abs(s) * (limping ? 2.5f : 4.5f) * mb) + (br * 2.0f * (1f - mb));
        float limpDip = (limping && mb > 0.2f) ? Math.max(0f, s) * 7f * mb : 0f;
        float drawH = baseH * squash * (1f + 0.014f * br * (1f - mb));
        float drawW = baseH * (refW / refH) * (1f + (1f - squash) * 0.25f);
        float torsoRot = deadPose ? -42f : leanDeg + ((limping ? 7f : 4f) + 2.5f * s) * mb + (1.4f * br + (float) Math.sin(time * 1.1f) * 0.9f) * (1f - mb);
        float rx = Math.max(44f, Math.min(W - 44f, cx + weightShift));
        float topY = floorY - drawH - bob + limpDip;
        float dirSign = flip ? -1f : 1f;

        float torsoRad = (float) Math.toRadians(torsoRot);
        float cT = (float) Math.cos(torsoRad), sT = (float) Math.sin(torsoRad);
        float spineLen = ((hip - neck) / refH) * drawH;
        float hxOff = sT * spineLen * dirSign;
        float hyOff = (1f - cT) * spineLen;

        float effectiveScarf = (-56f + (float) Math.sin(time * 1.6f) * 3.5f) * (1f - mb) + (-10f + scarfWave) * mb;

        drawShadow(o, rx, floorY, drawW, alpha);
        drawRigPart(o, "rig_hero_scarf", 5, 40, 54, 31,
            refW, refH, rx + hxOff, topY + hyOff, drawW, drawH, flip, alpha,
            torsoRot * 0.85f + effectiveScarf, 50f, 44f);
        if (mb < 0.22f && !deadPose) {
            drawRigPart(o, "rig_hero_idle_legs", 0, hip - ov, refW, refH - (hip - ov),
                refW, refH, rx, topY, drawW, drawH, flip, alpha, 0f, refW * 0.5f, hip);
        } else {
            drawRigPart(o, "rig_hero_leg_b", 0, hip - ov, split + legOv, refH - (hip - ov),
                refW, refH, rx, topY, drawW, drawH, flip, alpha, legB, split * 0.55f, hip);
            drawRigPart(o, "rig_hero_leg_f", split - legOv, hip - ov, refW - (split - legOv), refH - (hip - ov),
                refW, refH, rx, topY, drawW, drawH, flip, alpha, legF, split + (refW - split) * 0.45f, hip);
        }
        drawRigPart(o, "rig_hero_torso", 0, neck - ov, refW, (hip + ov) - (neck - ov),
            refW, refH, rx, topY, drawW, drawH, flip, alpha, torsoRot, refW * 0.5f, hip);
        drawRigPart(o, "rig_hero_head", 0, 0, refW, neck + ov,
            refW, refH, rx + hxOff, topY + hyOff, drawW, drawH, flip, alpha,
            torsoRot * 0.5f + headRot, refW * 0.5f, neck);

        // Передняя рука + видимое оружие в руке ДО, ВО ВРЕМЯ и ПОСЛЕ удара (#32)!
        if (!deadPose && weaponSprite != null) {
            float shLocalX = -drawW * 0.04f;
            float shLocalY = -spineLen * 0.72f;
            float shX = rx + dirSign * (shLocalX * cT - shLocalY * sT);
            float shY = topY + (hip / refH) * drawH + (shLocalX * sT + shLocalY * cT);
            drawSwingArm(o, "rig_hero_arm", weaponSprite, shX, shY, drawW * 0.42f, drawH * 0.082f, armAngleDeg, flip, alpha, true);
        }
    }

    // ---------- Пиктограммы кнопок ----------
    static void drawBtnPictogram(List<DrawCmd> o, String id, String label, float cx, float cy, int col) {
        if (id == null) return;
        String L = label == null ? "" : label;
        if (id.equals("action") || id.equals("go")) {
            if (L.contains("БИТЬ")) {
                o.add(DrawCmd.line(cx - 11, cy + 11, cx + 11, cy - 11, col, 4));
                o.add(DrawCmd.line(cx - 11, cy - 11, cx + 11, cy + 11, col, 3));
                o.add(DrawCmd.circle(cx, cy, 4, col));
            } else if (L.contains("ОГОНЬ")) {
                r(o, cx - 12, cy - 6, 22, 7, col); r(o, cx - 10, cy, 7, 11, col);
                o.add(DrawCmd.circle(cx + 13, cy - 3, 3f, GOLD));
            } else if (L.contains("ВЗЯТЬ")) {
                rr(o, cx - 8, cy - 2, 16, 12, 4, col);
                for (int i = 0; i < 4; i++) r(o, cx - 7 + i * 5, cy - 12, 3, 11, col);
            } else if (L.contains("СПРЯТАТЬ") || L.contains("ВЫЛЕЗ") || L.contains("ОТМЕНА")) {
                r(o, cx - 13, cy + 3, 26, 4, col); r(o, cx - 13, cy - 8, 3, 17, col); r(o, cx + 10, cy - 8, 3, 17, col);
                o.add(DrawCmd.circle(cx - 4, cy - 2, 3.2f, col)); o.add(DrawCmd.circle(cx + 4, cy - 2, 3.2f, col));
            } else if (L.contains("ОКНО")) {
                rrs(o, cx - 11, cy - 11, 22, 22, 3, col, 2);
                o.add(DrawCmd.line(cx, cy - 11, cx, cy + 11, col, 2));
                o.add(DrawCmd.line(cx - 11, cy, cx + 11, cy, col, 2));
            } else if (L.contains("ПОГОВОРИТЬ")) {
                rr(o, cx - 12, cy - 10, 24, 16, 5, col);
                o.add(DrawCmd.poly(new float[]{cx - 5, cy + 5, cx + 2, cy + 5, cx - 7, cy + 13}, col));
            } else if (L.contains("ЩИТОК")) {
                o.add(DrawCmd.poly(new float[]{cx + 3, cy - 12, cx - 6, cy + 1, cx + 1, cy + 1, cx - 3, cy + 12, cx + 7, cy - 1, cx, cy - 1}, col));
            } else if (L.contains("ПОСТУЧАТЬ")) {
                o.add(DrawCmd.circle(cx, cy, 9, col));
                o.add(DrawCmd.circle(cx, cy, 4, WOOD_DARK));
            } else if (L.contains("ЧАЙ")) {
                rr(o, cx - 9, cy - 5, 16, 13, 4, col); rrs(o, cx + 6, cy - 3, 5, 7, 2, col, 2);
            } else if (L.contains("ЗАПИСКА")) {
                rr(o, cx - 9, cy - 11, 18, 22, 2, col);
                o.add(DrawCmd.line(cx - 5, cy - 5, cx + 5, cy - 5, INK, 2));
                o.add(DrawCmd.line(cx - 5, cy + 1, cx + 5, cy + 1, INK, 2));
            } else {
                // Открывающаяся дверь
                rrs(o, cx - 10, cy - 13, 20, 26, 2, col, 2);
                o.add(DrawCmd.poly(new float[]{cx - 9, cy - 12, cx + 3, cy - 8, cx + 3, cy + 9, cx - 9, cy + 12}, col));
                o.add(DrawCmd.circle(cx + 6, cy, 2.2f, col));
            }
        } else if (id.equals("sec")) {
            if (L.contains("СВЕТ") || L.contains("БАТАР")) {
                rrs(o, cx - 11, cy - 7, 18, 14, 3, col, 2); r(o, cx + 7, cy - 4, 4, 8, col);
                if (L.contains("ВКЛ") || L.contains("БАТАР")) r(o, cx - 8, cy - 4, 12, 8, col);
            } else if (L.contains("ДЫШ") || L.contains("ВДОХ") || L.contains("ВЫДОХ")) {
                o.add(DrawCmd.circle(cx - 5, cy, 7, col)); o.add(DrawCmd.circle(cx + 5, cy, 7, col));
            } else {
                o.add(DrawCmd.poly(new float[]{cx - 10, cy + 4, cx + 4, cy - 10, cx + 4, cy - 3, cx + 12, cy - 3, cx + 12, cy + 5, cx + 4, cy + 5, cx + 4, cy + 12}, col));
            }
        } else if (id.equals("pause")) {
            r(o, cx - 8, cy - 10, 5, 20, col); r(o, cx + 3, cy - 10, 5, 20, col);
        } else if (id.equals("mute")) {
            o.add(DrawCmd.poly(new float[]{cx - 11, cy - 4, cx - 5, cy - 4, cx + 3, cy - 11, cx + 3, cy + 11, cx - 5, cy + 4, cx - 11, cy + 4}, col));
        } else if (id.equals("vibrate")) {
            rrs(o, cx - 5, cy - 10, 10, 20, 2, col, 2);
            o.add(DrawCmd.line(cx - 10, cy - 5, cx - 10, cy + 5, col, 2));
            o.add(DrawCmd.line(cx + 10, cy - 5, cx + 10, cy + 5, col, 2));
        } else if (id.equals("start") || id.equals("continue") || id.equals("resume") || id.equals("retry")) {
            o.add(DrawCmd.poly(new float[]{cx - 7, cy - 11, cx + 11, cy, cx - 7, cy + 11}, col));
        } else if (id.equals("open_settings")) {
            rrs(o, cx - 9, cy - 9, 18, 18, 9, col, 3);
            o.add(DrawCmd.circle(cx, cy, 4, col));
        } else if (id.equals("open_backpack")) {
            rr(o, cx - 10, cy - 8, 20, 18, 4, col); r(o, cx - 10, cy - 2, 20, 3, WOOD_DARK);
        } else if (id.equals("journal")) {
            rrs(o, cx - 9, cy - 11, 18, 22, 2, col, 2);
            o.add(DrawCmd.line(cx - 5, cy - 4, cx + 5, cy - 4, col, 2));
            o.add(DrawCmd.line(cx - 5, cy + 2, cx + 5, cy + 2, col, 2));
        } else if (id.equals("back") || id.equals("menu")) {
            o.add(DrawCmd.poly(new float[]{cx - 10, cy, cx + 2, cy - 10, cx + 2, cy + 10}, col));
            r(o, cx + 1, cy - 3, 9, 6, col);
        }
    }

    static void drawPictogram(List<DrawCmd> o, String k, float x, float y) {
        int c = TEXT, gold = GOLD;
        if ("med".equals(k)) { rr(o, x - 12, y - 12, 24, 24, 5, 0xFFF2EDE4); r(o, x - 3, y - 8, 6, 16, 0xFFC83434); r(o, x - 8, y - 3, 16, 6, 0xFFC83434); }
        else if ("food".equals(k)) { rr(o, x - 13, y - 7, 26, 14, 5, 0xFFD99A4E); }
        else if ("key".equals(k)) { o.add(DrawCmd.circle(x - 6, y, 6, gold)); o.add(DrawCmd.line(x, y, x + 13, y, gold, 4)); o.add(DrawCmd.line(x + 9, y, x + 9, y + 6, gold, 3)); }
        else if ("battery".equals(k)) { rrs(o, x - 8, y - 11, 16, 22, 3, c, 2); r(o, x - 4, y - 4, 8, 12, gold); }
        else if ("gun".equals(k)) { r(o, x - 12, y - 6, 24, 7, c); r(o, x - 11, y, 8, 12, 0xFF7D6248); }
        else if ("ammo".equals(k)) { for (int i = -1; i <= 1; i++) r(o, x + i * 7 - 2, y - 5, 5, 14, gold); }
        else if ("weapon".equals(k)) { o.add(DrawCmd.line(x - 11, y + 11, x + 10, y - 10, c, 5)); }
        else if ("backpack".equals(k)) { rr(o, x - 12, y - 10, 24, 22, 5, 0xFF6B4C32); rrs(o, x - 12, y - 10, 24, 22, 5, gold, 2); }
        else if ("bottle".equals(k)) { rr(o, x - 5, y - 4, 10, 17, 3, 0xFF6BA8B8); r(o, x - 3, y - 12, 6, 8, 0xFF8CCAD8); }
        else if ("belt".equals(k)) { rrs(o, x - 13, y - 5, 26, 10, 3, 0xFFB8864B, 3); }
        else if ("rod".equals(k)) { o.add(DrawCmd.line(x - 13, y + 11, x + 13, y - 11, gold, 5)); }
        else if ("glass".equals(k)) { o.add(DrawCmd.poly(new float[]{x - 9, y + 9, x, y - 13, x + 10, y + 5}, 0xFFC8E8FF)); }
        else { o.add(DrawCmd.poly(new float[]{x, y - 13, x + 5, y - 4, x + 13, y, x + 5, y + 4, x, y + 13, x - 5, y + 4, x - 13, y, x - 5, y - 4}, gold)); }
    }

    static void lantern(List<DrawCmd> o, float x, float y, float sway, boolean lit, float flicker, boolean dangerWarn) {
        float lx = x + sway;
        o.add(DrawCmd.line(x, y - 28, lx, y - 13, BRASS, 3));
        rr(o, lx - 9, y - 13, 18, 5, 2, 0xFF3A2E22);
        r(o, lx - 11, y - 8, 22, 26, 0xFF241A12);
        if (lit) {
            glow(o, lx, y + 5, 44, dangerWarn ? 0xB8E0FF : 0xFFBE5A, (int) (96 * flicker));
            r(o, lx - 6, y - 4, 12, 18, dangerWarn ? 0xFFD9F0FF : 0xFFFFD98A);
            r(o, lx - 3, y - 1, 6, 12, 0xFFFFFFFF);
        } else {
            r(o, lx - 6, y - 4, 12, 18, 0xFF4A4238);
        }
        o.add(DrawCmd.line(lx - 11, y - 8, lx - 11, y + 18, BRASS, 2));
        o.add(DrawCmd.line(lx + 11, y - 8, lx + 11, y + 18, BRASS, 2));
        rr(o, lx - 9, y + 18, 18, 5, 2, 0xFF3A2E22);
    }

    static float flashlightFlicker(Game g) {
        if (!(g.flashlight && g.battery > 0)) return 0f;
        float warn = g.monsterWarningLevel();
        if (warn > 0f) {
            float wave = (float) (Math.sin(g.time * 31f) * Math.sin(g.time * 47f));
            return wave > (0.50f - warn * 0.42f) ? (0.14f + 0.25f * (1f - warn)) : 1.0f;
        }
        if (g.battery < 25f) return 0.45f + 0.55f * (0.5f + 0.5f * (float) Math.sin(g.time * 4.8f));
        return 1.0f;
    }

    static void dust(Game g, List<DrawCmd> o) {
        Random rr = new Random(7);
        for (int i = 0; i < 48; i++) {
            float x = (rr.nextInt(W) + (int) (g.time * 10)) % W;
            float y = 84 + (rr.nextInt(540) + (int) Math.sin(g.time + i) * 4);
            r(o, x, y, 2, 2, 0x3AFFEED2);
        }
    }

    // ---------- Главный цикл отрисовки ----------
    public static List<DrawCmd> frame(Game g) {
        List<DrawCmd> o = new ArrayList<>();
        float shakeX = g.shakeT > 0 ? (float) Math.sin(g.time * 95) * 7f * Math.min(1f, g.shakeT / 0.22f) : 0;
        float shakeY = g.shakeT > 0 ? (float) Math.cos(g.time * 115) * 4f * Math.min(1f, g.shakeT / 0.22f) : 0;

        switch (g.state) {
            case Game.MENU: menu(g, o); break;
            case Game.SETTINGS: settingsModal(g, o); break;
            case Game.HELP: help(g, o); break;
            case Game.JOURNAL: journal(g, o); break;
            case Game.INTRO: intro(g, o); break;
            case Game.END: end(g, o); break;
            case Game.PAUSE: play(g, o); pauseModal(g, o); break;
            case Game.BACKPACK: play(g, o); backpackModal(g, o); break;
            case Game.DIALOGUE: play(g, o); dialogueModal(g, o); break;
            case Game.NOTE: play(g, o); noteScroll(g, o); break;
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
                tser(o, g.transitionLabel, 640, 368, 42, ((int) (255 * Math.min(1f, f * 1.4f)) << 24) | (GOLD & 0xFFFFFF), true);
            }
        }

        if (shakeX != 0 || shakeY != 0) {
            for (DrawCmd d : o) {
                if (d.type == DrawCmd.CLIP_POP) continue;
                d.x += shakeX; d.y += shakeY;
                if (d.type == DrawCmd.LINE) { d.w += shakeX; d.h += shakeY; }
                if (d.type == DrawCmd.IMAGE && Math.abs(d.rot) > 0.01f) { d.pivotX += shakeX; d.pivotY += shakeY; }
                if (d.pts != null) for (int i = 0; i < d.pts.length; i++) d.pts[i] += (i % 2 == 0 ? shakeX : shakeY);
            }
        }

        // Клёпаные деревянно-латунные кнопки — БЕЗ смещения btnSlideY (100% совпадение хитбокса!).
        for (Btn b : buttons(g)) {
            if (!b.draw) continue;
            boolean isPressed = b.id != null && b.id.equals(g.pressedId);
            boolean isBounce = !isPressed && b.id != null && b.id.equals(g.bounceId) && g.btnBounceT > 0f;
            float sc = isPressed ? 0.94f : (isBounce ? (1.0f + 0.04f * (float) Math.sin((1f - g.btnBounceT / 0.18f) * Math.PI)) : 1.0f);
            float bw = b.w * sc, bh = b.h * sc;
            float bx0 = b.x + (b.w - bw) * 0.5f;
            float by = b.y + (b.h - bh) * 0.5f + (isPressed ? 2.5f : 0f);

            int fill = b.disabled ? WOOD_DIS
                : (b.style == 1 ? (isPressed ? BTN_GOLD_HI : BTN_GOLD)
                : (b.style == 2 ? (isPressed ? BTN_ATK_HI : BTN_ATK)
                : (b.style == 3 ? (isPressed ? BTN_ACT_HI : BTN_ACT)
                : (isPressed ? WOOD_HI : WOOD_MID))));
            int stroke = b.disabled ? 0x996B5E4E
                : (b.style == 1 ? BRASS_BRIGHT
                : (b.style == 2 ? RED
                : (b.style == 3 ? GREEN : BRASS)));
            int txtCol = b.disabled ? 0xBBAA9B86 : (b.style == 1 ? 0xFFFFF2CF : TEXT);
            int icoCol = b.disabled ? 0x998C7F6D : (b.style == 1 ? GOLD : (b.style == 2 ? RED : (b.style == 3 ? GREEN : BRASS)));
            float rad = b.style == 4 ? 9f : 13f;

            rr(o, bx0 + 1, by + (isPressed ? 2f : 5f), bw, bh, rad, 0xB8000000);
            rr(o, bx0, by, bw, bh, rad, fill);
            // Полоска запаса дыхания прямо внутри кнопки "sec" когда герой под полкой (#34)!
            if ("sec".equals(b.id) && (g.hidden || g.hideDir > 0) && g.state == Game.PLAY) {
                float frac = Math.max(0f, Math.min(1f, g.breathReserve / 100f));
                int barCol = g.breathExhaustT > 0f ? 0x88CC2222 : (frac < 0.30f ? 0x99E05232 : 0x7736A89C);
                rr(o, bx0 + 4, by + bh - 16, Math.max(4f, (bw - 8) * frac), 12, 4, barCol);
            }
            if (!b.disabled) {
                rr(o, bx0 + 5, by + 3, bw - 10, isPressed ? bh - 6 : 5, 3, isPressed ? 0x22FFE8B0 : 0x24FFE0A8);
            }
            rrs(o, bx0, by, bw, bh, rad, stroke, (b.style >= 1 && b.style <= 3) || isPressed ? 3 : 2);
            // Угловые заклёпки на крупных латунных кнопках
            if (bh >= 64f && bw >= 220f && !b.disabled) {
                float rv = 9f;
                for (float rx : new float[]{bx0 + rv, bx0 + bw - rv}) {
                    for (float ry : new float[]{by + rv, by + bh - rv}) {
                        o.add(DrawCmd.circle(rx, ry, 2.2f, BRASS_DARK));
                        o.add(DrawCmd.circle(rx - 0.5f, ry - 0.5f, 1.3f, stroke));
                    }
                }
            }

            boolean showIcon = bw >= 160f && !b.id.startsWith("up") && !b.id.startsWith("verb")
                && !b.id.equals("keepsake") && !b.id.equals("wagon0") && !b.id.startsWith("ev") && !b.id.startsWith("npc_");
            float txtX, maxTxtW;
            if (showIcon) {
                float icx = bx0 + 34f;
                drawBtnPictogram(o, b.id, b.label, icx, by + bh / 2f, icoCol);
                maxTxtW = bw - 68f;
                txtX = bx0 + 56f + maxTxtW / 2f;
            } else {
                maxTxtW = bw - 22f;
                txtX = bx0 + bw / 2f;
            }
            int maxSz = (bh >= 96 ? 29 : (bh >= 76 ? 25 : (bh >= 60 ? 22 : 19)));
            if (b.style == 4) maxSz = 20;
            int size = fitFont(b.label, maxTxtW, maxSz, 13);
            tsc(o, b.label, txtX, by + bh / 2f + size * 0.35f, size, txtCol);
        }

        for (Game.Ripple rp : g.ripples) {
            float p = 1f - rp.t / rp.maxT;
            float rad = 10f + p * 34f;
            rrs(o, rp.x - rad, rp.y - rad, rad * 2, rad * 2, rad, (((int) (175 * (1f - p))) << 24) | (rp.color & 0xFFFFFF), 2);
        }
        return o;
    }

    // ---------- Длинный прокручиваемый коридор: 8 дверей, 6 тем, тамбуры и стрелки выхода ----------
    static void corridor(Game g, List<DrawCmd> o, Game.Wagon w) {
        float swayY = (float) Math.sin(g.time * 4.2f) * 1.2f;
        int th = (w != null) ? Math.max(0, Math.min(5, w.theme)) : 0;
        String tKey = Content.CARRIAGE_THEME_KEYS[th];
        img(o, "bg_corr_" + tKey, -g.camX, swayY, Game.WORLD_W, H, false, 255);
        if (w != null) r(o, 0, 72, W, H - 72, (0x10 << 24) | (Content.WAGON_LIGHT[w.light] & 0xFFFFFF));

        if (w != null && (w.fuseBroken || w.anomaly == 0 || w.anomaly == 4 || g.anomalyPulseT > 0)) {
            if ((float) Math.sin(g.time * 18f) > 0.35f) r(o, 0, 72, W, H - 72, 0x26000612);
        }

        // Тварь на багажной полке сверху (#40) — выдаёт себя силуэтом и падающей пылью!
        if (w != null) {
            for (Game.Enemy e : w.enemies) {
                if (e.dead || e.loc != -1 || !e.onRack) continue;
                float ex = wx(g, e.x);
                if (ex < -100 || ex > W + 100) continue;
                rr(o, ex - 38, 178 + swayY, 76, 30, 12, 0xEE181214);
                o.add(DrawCmd.circle(ex - 10, 194 + swayY, 3.2f, 0xFFFFD87A));
                o.add(DrawCmd.circle(ex + 6, 194 + swayY, 3.2f, 0xFFFFD87A));
                for (int di = 0; di < 3; di++) {
                    float dy = ((g.time * 65f + di * 28f) % 90f);
                    r(o, ex - 12 + di * 12, 210 + dy, 3, 3, 0x99C8B89A);
                }
            }
        }

        Game.Target tgt = g.resolveTarget();
        // 8 реальных сдвижных дверей купе (#38)
        for (int i = 0; i < Game.COMPS; i++) {
            float cx = wx(g, Game.DOOR_X[i]);
            if (cx < -160 || cx > W + 160) continue;
            float dx0 = cx - DOOR_W_CORR / 2f;
            float dy0 = DOOR_TOP_CORR + swayY;
            boolean targeted = tgt.kind == Game.Target.T_DOOR && tgt.idx == i;
            boolean cLock = w != null && w.compLocked[i];
            float rattle = (g.lockedRattleT > 0 && g.lockedRattleIdx == i) ? (float) Math.sin(g.time * 85f) * 5f : 0f;

            float openAmt = 0f;
            if (g.doorAnimT > 0 && g.doorAnimKind == 0 && g.doorAnimTarget == i) {
                float dp = 1f - g.doorAnimT / Math.max(0.01f, g.doorAnimDur);
                openAmt = dp < 0.24f ? 0f : (dp < 0.62f ? (dp - 0.24f) / 0.38f : (dp < 0.86f ? 1f : Math.max(0f, 1f - (dp - 0.86f) / 0.14f)));
            } else if (g.doorOpenT > 0 && g.doorOpenIdx == i) {
                openAmt = Math.min(1f, g.doorOpenT / 0.45f);
            } else if (g.anomalyDoorT > 0 && g.anomalyDoorIdx == i) {
                openAmt = 0.58f * (float) Math.sin(Math.min(1f, g.anomalyDoorT / 1.4f) * Math.PI);
            }
            openAmt = Math.max(0f, Math.min(1f, openAmt));

            if (openAmt > 0.02f) {
                int lcol = (g.anomalyDoorT > 0 && g.anomalyDoorIdx == i) ? 0x9B7BD4 : 0xFFD990;
                r(o, dx0 + 2, dy0 + 2, DOOR_W_CORR - 4, DOOR_H_CORR - 4, (((int) (150 * openAmt)) << 24) | lcol);
                glow(o, cx, dy0 + DOOR_H_CORR * 0.52f, 118, lcol, (int) (90 * openAmt));
            }
            float visW = Math.max(12f, DOOR_W_CORR * (1f - openAmt * 0.85f));
            img(o, "door_leaf_" + tKey, dx0 + (DOOR_W_CORR - visW) + rattle, dy0, visW, DOOR_H_CORR, false, 255);

            if (targeted) {
                glow(o, cx, dy0 + DOOR_H_CORR * 0.48f, 115, 0xFFBE5A, 55);
                rrs(o, dx0 - 5, dy0 - 5, DOOR_W_CORR + 10, DOOR_H_CORR + 6, 4, BRASS_BRIGHT, 3);
            }

            // Латунная табличка номера купе над рамой двери
            rr(o, cx - 56, 244 + swayY, 112, 34, 5, targeted ? BRASS_BRIGHT : BRASS);
            rrs(o, cx - 56, 244 + swayY, 112, 34, 5, INK, 2);
            tc(o, "КУПЕ " + (i + 1), cx, 268 + swayY, 19, INK);

            // Состояние двери: замок / мел / враг
            if (cLock) {
                rr(o, cx - 52, 282 + swayY, 104, 24, 5, 0xF0521616);
                rrs(o, cx - 52, 282 + swayY, 104, 24, 5, RED, 1);
                tc(o, w.knocked[i] ? "ЗАПЕРТО" : "ПОСТУЧИ", cx, 299 + swayY, 13, 0xFFFFDFDC);
            } else if (w != null && w.chalk[i]) {
                rr(o, cx - 44, 210 + swayY, 88, 24, 5, 0xE614281C);
                rrs(o, cx - 44, 210 + swayY, 88, 24, 5, GREEN, 1);
                tc(o, "МЕЛ", cx, 227 + swayY, 13, GREEN);
            }
            if (w != null) {
                for (Game.Enemy e : w.enemies) if (!e.dead && e.loc == i) {
                    rr(o, cx - 64, 282 + swayY, 128, 24, 5, 0xEC5A1616);
                    rrs(o, cx - 64, 282 + swayY, 128, 24, 5, RED, 1);
                    tc(o, "! ШУМ ВНУТРИ", cx, 299 + swayY, 13, 0xFFFFD4D0);
                    break;
                }
            }
        }

        // Электрощиток в центре коридора
        float fx = wx(g, Game.FUSE_X);
        if (w != null && fx > -80 && fx < W + 80) {
            if (w.fuseBroken && !w.fuseFixed) {
                if ((float) Math.sin(g.time * 24f) > 0.25f) glow(o, fx, 420 + swayY, 52, 0xA8DCFF, 95);
                rr(o, fx - 46, 332 + swayY, 92, 26, 5, WOOD_DARK);
                rrs(o, fx - 46, 332 + swayY, 92, 26, 5, GOLD, 2);
                tc(o, "ЩИТОК", fx, 350 + swayY, 14, GOLD);
            } else if (w.fuseFixed) {
                o.add(DrawCmd.circle(fx, 404 + swayY, 5, GREEN));
            }
        }

        // Служебный переход
        float scx = wx(g, Game.SHORTCUT_X);
        if (w != null && w.shortcut && g.wagon > 1 && scx > -100 && scx < W + 100) {
            glow(o, scx, 385 + swayY, 64, 0x9FE4D6, 48);
            rr(o, scx - 52, 344 + swayY, 104, 28, 6, WOOD_DARK);
            rrs(o, scx - 52, 344 + swayY, 104, 28, 6, TEAL, 2);
            tc(o, "ПЕРЕХОД", scx, 364 + swayY, 14, TEAL);
        }

        // Физические таблички тамбурных выходов над реальными дверьми + крупные краевые указатели (#37)!
        boolean rightLocked = w != null && w.locked && !w.unlocked;
        float rattleR = (g.lockedRattleT > 0 && g.lockedRattleIdx == Game.COMPS) ? (float) Math.sin(g.time * 85f) * 6f : 0f;
        float rExitScr = wx(g, Game.RIGHT_EXIT_X);
        String rLbl = g.wagon == 1 ? "ЛОКОМОТИВ >" : (rightLocked ? "ЗАКРЫТО >" : "ВАГОН " + (g.wagon - 1) + " >");
        if (rExitScr <= W - 20f) {
            rr(o, rExitScr - 92 + rattleR, 214 + swayY, 184, 46, 8, rightLocked ? 0xF25A1616 : WOOD_DARK);
            rrs(o, rExitScr - 92 + rattleR, 214 + swayY, 184, 46, 8, rightLocked ? RED : GOLD, 2);
            tsc(o, rLbl, rExitScr + rattleR, 244 + swayY, 18, rightLocked ? RED : GOLD);
            r(o, rExitScr - 56, FLOOR_CORR - 4, 112, 6, rightLocked ? RED : GREEN);
        } else {
            // Крупный краевой указатель выхода в верхнем тёмном фризе (не закрывает таблички КУПЕ 1..8 и ЩИТОК!).
            float pulse = 0.72f + 0.28f * (float) Math.sin(g.time * 4.0f);
            rr(o, W - 188, 122, 176, 48, 10, rightLocked ? 0xF25A1616 : WOOD_DARK);
            rrs(o, W - 188, 122, 176, 48, 10, rightLocked ? RED : BRASS_BRIGHT, 3);
            tsc(o, rLbl, W - 100, 153, 18, (((int) (255 * pulse)) << 24) | ((rightLocked ? RED : GOLD) & 0xFFFFFF));
        }

        float lExitScr = wx(g, Game.LEFT_EXIT_X);
        String lLbl = g.wagon < Game.WAGONS ? "< ВАГОН " + (g.wagon + 1) : "ТУПИК";
        if (lExitScr >= 20f) {
            rr(o, lExitScr - 84, 214 + swayY, 168, 46, 8, WOOD_DARK);
            rrs(o, lExitScr - 84, 214 + swayY, 168, 46, 8, BRASS, 2);
            tsc(o, lLbl, lExitScr, 244 + swayY, 18, TEXT);
            r(o, lExitScr - 56, FLOOR_CORR - 4, 112, 6, GOLD);
        } else if (g.wagon < Game.WAGONS) {
            rr(o, 12, 122, 160, 48, 10, WOOD_DARK);
            rrs(o, 12, 122, 160, 48, 10, BRASS, 2);
            tsc(o, lLbl, 92, 153, 17, DIM);
        }
    }

    // ---------- Купе: точная обрезка окон, NPC, спящие твари и видимый выход ----------
    static String compBg(Game g) {
        Game.Wagon w = g.cur();
        if (w == null || g.comp < 0) return "bg_compartment";
        switch (w.decor[g.comp]) {
            case 3: case 6: case 12: return "bg_comp_kid";
            case 5: case 9: case 13: return "bg_comp_wedding";
            case 0: case 8: case 14: return "bg_comp_military";
            case 4: case 10: case 11: case 15: return "bg_comp_burnt";
            default: return "bg_compartment";
        }
    }

    static void compartment(Game g, List<DrawCmd> o) {
        float swayY = (float) Math.sin(g.time * 4.2f) * 1.1f;
        String bg = compBg(g);
        img(o, bg, 0, swayY, W, H, false, 255);
        r(o, 0, 0, W, H, 0x16000810);

        // СТРОГО ОБРЕЗАННЫЕ по пиксельной раме окна эффекты погоды и отражений (#36)!
        float[] wr = windowRect(bg);
        o.add(DrawCmd.clipPush(wr[0], wr[1] + swayY, wr[2], wr[3]));
        windowWeather(g, o, wr[0], wr[1] + swayY, wr[2], wr[3]);
        Game.Wagon w = g.cur();
        if (w != null && w.anomaly == 2) {
            float reflA = 0.22f + 0.14f * (float) Math.sin(g.time * 2.1f);
            drawEnemyRig(o, g.scenario, Game.E_IDLE, wr[0] + wr[2] * 0.5f, wr[1] + wr[3] + swayY + 24f, 175f, true, g.time, 0f, 0f, reflA, 0f, false);
        }
        o.add(DrawCmd.clipPop());

        // Живой сюжетный NPC в купе (покачивается с поездом #42)
        if (w != null && g.comp >= 0 && w.npcIdx[g.comp] >= 0) {
            Content.NpcDef npc = Content.SCENARIO_NPCS[g.scenario][w.npcIdx[g.comp]];
            float nbob = (float) Math.sin(g.time * 2.1f) * 2.5f;
            glow(o, 835, 490, 95, 0xFFCC78, 34);
            drawShadow(o, 835, FLOOR_COMP, 130f, 220);
            imgRot(o, "npc_" + npc.spriteIdx, 760, 396 + nbob + swayY, 150f, 246f, true, 255,
                (float) Math.sin(g.time * 1.3f) * 1.6f, 835f, FLOOR_COMP);
        }

        // Тварь на верхней полке (#40) — видна по глазам и сыплющейся пыли!
        if (w != null && g.comp >= 0) {
            for (Game.Enemy e : w.enemies) {
                if (e.dead || e.loc != g.comp) continue;
                if (e.sleeping) {
                    rr(o, 118, 226 + swayY, 168, 38, 16, 0xEE181214);
                    o.add(DrawCmd.circle(244, 246 + swayY, 3.6f, 0xFFFFD87A));
                    o.add(DrawCmd.circle(262, 246 + swayY, 3.6f, 0xFFFFD87A));
                    for (int di = 0; di < 3; di++) {
                        float dy = ((g.time * 58f + di * 36f) % 120f);
                        r(o, 180 + di * 34, 266 + dy, 3, 3, 0x99C8B89A);
                    }
                } else if (e.disguised) {
                    float bob = (float) Math.sin(g.time * 0.8f) * 1.2f;
                    drawShadow(o, wx(g, e.x), FLOOR_COMP, 128f, 220);
                    img(o, "npc_5", wx(g, e.x) - 70f, 398f + bob + swayY, 140f, 242f, true, 235);
                }
            }
        }

        // Тонкий пар от латунного самовара
        if ("bg_compartment".equals(bg)) {
            boolean teaAvail = w != null && g.comp >= 0 && !w.teaDone[g.comp];
            for (int si = 0; si < (teaAvail ? 5 : 2); si++) {
                float ph = (g.time * 0.52f + si * 0.20f) % 1f;
                float py = 338f + swayY - ph * 62f;
                float px = 556f + (float) Math.sin(g.time * 2.0f + si * 1.7f) * (4f + ph * 8f);
                o.add(DrawCmd.circle(px, py, 4f + ph * 8f, (((int) ((teaAvail ? 68 : 34) * (1f - ph))) << 24) | 0xE6EEF2));
            }
        }

        // Всегда видимый реальный выход справа (#37 — без избыточной подписьки "в коридор").
        boolean near = g.px > Game.EXIT_X - 190f;
        if (near) {
            glow(o, 1110, 380, 170, 0xFFBE5A, 60);
            rrs(o, 1020, 180, 182, 415, 6, BRASS_BRIGHT, 3);
        }
        rr(o, 1022, 126, 180, 46, 8, WOOD_DARK);
        rrs(o, 1022, 126, 180, 46, 8, GREEN, 2);
        tsc(o, "ВЫХОД >", 1112, 157, 23, GREEN);
        r(o, 1032, FLOOR_COMP - 4, 158, 6, GREEN);
    }

    static void smokingRoom(Game g, List<DrawCmd> o) {
        float swayY = (float) Math.sin(g.time * 4.2f) * 1.1f;
        img(o, "bg_smoking", 0, swayY, W, H, false, 255);
        float[] wr = windowRect("bg_smoking");
        o.add(DrawCmd.clipPush(wr[0], wr[1] + swayY, wr[2], wr[3]));
        windowWeather(g, o, wr[0], wr[1] + swayY, wr[2], wr[3]);
        o.add(DrawCmd.clipPop());

        glow(o, 640, 165, 220, 0xFFBE5A, 55);
        for (int i = 0; i < 6; i++) {
            float ph = (g.time * 0.45f + i / 6f) % 1f;
            float sy = 482f - ph * 145f;
            float sxp = 830f + (float) Math.sin(g.time * 1.6f + i * 1.3f) * (8f + ph * 18f);
            o.add(DrawCmd.circle(sxp, sy, 6f + ph * 22f, (((int) (70 * (1f - ph))) << 24) | 0xD8E4E8));
        }

        rr(o, 32, 174, 196, 52, 8, WOOD_DARK);
        rrs(o, 32, 174, 196, 52, 8, BRASS, 2);
        tsc(o, "< ВАГОН " + g.smokeLeftWagon, 130, 208, 20, TEXT);
        rr(o, W - 228, 174, 196, 52, 8, WOOD_DARK);
        rrs(o, W - 228, 174, 196, 52, 8, BRASS_BRIGHT, 2);
        tsc(o, "ВАГОН " + g.smokeRightWagon + " >", W - 130, 208, 20, GOLD);
        rr(o, 404, 174, 472, 38, 8, WOOD_DARK);
        rrs(o, 404, 174, 472, 38, 8, GREEN, 2);
        tsc(o, "СЕЙФ-ЗОНА · СОХРАНЕНО", 640, 200, 18, TEAL);
    }

    static void windowWeather(Game g, List<DrawCmd> o, float x0, float y0, float w, float h) {
        if (g.weather == Game.W_TUNNEL) {
            r(o, x0, y0, w, h, 0xEE04060A);
            // Бетонные арки и тёплые лампы стены тоннеля
            float archX = x0 + ((w + 140f) - ((g.time * 380f) % (w + 140f))) - 70f;
            r(o, archX, y0, 14, h, 0xCC18181E);
            float lx = x0 + ((w + 200f) - ((g.time * 420f) % (w + 200f))) - 100f;
            glow(o, lx, y0 + h * 0.42f, 36, 0xFF9A52, 120);
            o.add(DrawCmd.circle(lx, y0 + h * 0.42f, 4, 0xFFFFE6B8));
            return;
        }
        if (g.weather == Game.W_RAIN) {
            r(o, x0, y0, w, h, 0x3608121E);
            Random rr = new Random(99);
            for (int i = 0; i < 28; i++) {
                float rx = x0 + ((rr.nextFloat() * w + g.time * 120f) % w);
                float ry = y0 + ((rr.nextFloat() * h + g.time * 360f) % h);
                o.add(DrawCmd.line(rx, ry, rx - 9f, ry + 20f, 0x99B8D8F5, 2));
            }
            passingPoles(g, o, x0, y0, w, h);
            return;
        }
        if (g.weather == Game.W_STATION) {
            r(o, x0, y0, w, h, 0x2620140A);
            for (int i = 0; i < 3; i++) {
                float lx = x0 + ((w + 220f) - ((g.time * 340f + i * 165f) % (w + 220f))) - 110f;
                glow(o, lx, y0 + h * 0.34f, 48, 0xFFD990, 110);
                r(o, lx - 2, y0 + h * 0.34f, 4, h * 0.66f, 0x991A1818);
            }
            r(o, x0, y0 + h * 0.78f, w, h * 0.22f, 0x662E2822);
            return;
        }
        snow(g, o, 22, x0, y0, w, h, 50f, 128);
        passingPoles(g, o, x0, y0, w, h);
    }

    // ---------- Герой: полноразмерные прятки (#35), реальный взмах оружием (#32) ----------
    static void hero(Game g, List<DrawCmd> o, float hx, float floor) {
        float squash = 1f, leanDeg = g.visualTilt * 7f, headRot = 0f, alpha = 255f;
        float scarfWave = (g.moveBlend > 0.1f ? (float) Math.sin(g.walkT * 18f) * 14f : 0f);
        String badge = null;
        boolean deadPose = false;

        if (g.glanceT > 0f && g.moveBlend < 0.2f && !g.hidden) {
            headRot += g.glanceDir * 16f * (float) Math.sin((1f - g.glanceT) * Math.PI);
        }

        // 4-фазная сцена двери
        float doorScale = 1f, doorShiftX = 0f;
        if (g.doorAnimT > 0f) {
            float dp = 1f - g.doorAnimT / Math.max(0.01f, g.doorAnimDur);
            if (dp < 0.24f) { float p = dp / 0.24f; leanDeg += 14f * p; headRot += 8f * p; }
            else if (dp < 0.62f) { leanDeg += 10f; }
            else if (dp < 0.86f) {
                float p = (dp - 0.62f) / 0.24f;
                doorScale = 1f - 0.14f * p; alpha = 255f - 95f * p;
                float tDoorX = g.doorAnimKind == 0 ? wx(g, Game.DOOR_X[g.doorAnimTarget])
                    : (g.doorAnimKind == 1 ? wx(g, Game.EXIT_X + 20f) : hx + g.facing * 26f);
                doorShiftX = (tDoorX - hx) * p * 0.65f; leanDeg += 12f;
            } else { doorScale = 0.86f; alpha = 115f; }
        }

        float pickupP = g.pickupBlend > 0f ? (1f - g.pickupBlend / 0.48f) : -1f;
        if (pickupP >= 0f) {
            float curve = (float) Math.sin(pickupP * Math.PI);
            squash = Math.min(squash, 1f - 0.24f * curve); leanDeg += 24f * curve; headRot += 16f * curve;
        }
        if (g.animT > 0) {
            float p = 1f - g.animT / g.animDur, curve = (float) Math.sin(p * Math.PI);
            switch (g.anim) {
                case "eat": headRot -= 10f * curve; badge = "+ЗД"; break;
                case "med": headRot -= 6f * curve; badge = "++"; break;
                case "battery": leanDeg += 8f * curve; headRot += 10f * curve; badge = "БАТ."; break;
                case "note": leanDeg += 10f * curve; headRot += 12f * curve; break;
                case "block": squash = Math.min(squash, 1f - 0.10f * curve); leanDeg -= 12f * curve; break;
                case "dodge": squash = Math.min(squash, 1f - 0.24f * curve); leanDeg += 28f * curve; break;
                case "hurt": leanDeg -= 24f * curve; headRot -= 18f * curve; break;
                case "death": squash = 1f - 0.42f * p; deadPose = true; break;
                case "no": headRot += (float) Math.sin(p * Math.PI * 4) * 12f; break;
                case "smoke": squash = Math.min(squash, 1f - 0.12f * curve); headRot -= 8f * curve; badge = "тепло"; break;
            }
        }

        // ПОЛНОРАЗМЕРНЫЕ ПРЯТКИ ПОД ПОЛКОЙ (100% человеческий масштаб — НОЛЬ уменьшения роста #35!)
        float hb = g.hidden ? 1f : Math.max(0f, Math.min(1f, g.hideBlend));
        if (hb > 0.01f) {
            float startScrX = wx(g, g.hideStartX);
            if (hb < 0.34f) {
                // Фаза 1: приседание на колени рядом с полкой (100% базовый рост 286px сгибанием корпуса!)
                float p = hb / 0.34f;
                float cx = startScrX + (345f - startScrX) * p;
                float kneeDip = 48f * p;
                drawShadow(o, cx, floor, 190f, 230);
                // Полноразмерный риг с сильным наклоном корпуса и согнутыми коленями
                drawHeroRig(o, cx, floor + kneeDip * 0.45f, 286f, true, g.time, 0f, 0.45f * p, 1f - 0.12f * p,
                    48f * p, 16f * p, 0f, 255, false, false, 72f * p + 26f, null);
            } else if (hb < 0.78f) {
                // Фаза 2: ползает горизонтально на четвереньках ПОД раму нижней полки (100% длина тела ~256px!)
                float p = (hb - 0.34f) / 0.44f;
                float cx = 345f - 148f * p;
                float crawlbob = (float) Math.sin(p * Math.PI * 4.0) * 4f;
                o.add(DrawCmd.clipPush(58f, 554f, 440f, 96f));
                glow(o, cx, 608f, 70, 0xFFE9B0, 18);
                imgRot(o, "rig_hero_under", cx - 128f, 562f + crawlbob, 256f, 92f, false, 255, -6f + crawlbob, cx, 608f);
                o.add(DrawCmd.clipPop());
                // Рама нижней полки точно по нарисованному матрасу bg_compartment.png (y=536..556)
                r(o, 52, 536, 326, 20, 0xF22E1A10);
                r(o, 52, 536, 326, 3, 0xFF6B4628);
            } else {
                // Фаза 3: полностью лёжа под полкой, виден край пальто и живые глаза (+ пар изо рта на выдохе!)
                float br = g.holdingBreath ? 0f : (float) Math.sin(g.time * 3.0f) * 2.0f;
                float shiver = (g.breathExhaustT > 0f || g.breathReserve < 28f) ? (float) Math.sin(g.time * 42f) * 2.5f : 0f;
                o.add(DrawCmd.clipPush(58f, 554f, 300f, 96f));
                r(o, 58, 556, 300, 94, 0x99060403);
                img(o, "rig_hero_under", 84f + shiver, 562f + br, 248f, 88f, false, 255);
                o.add(DrawCmd.clipPop());
                // Деревянный брус полки перекрывает тело сверху (без резанья матраса!)
                r(o, 52, 536, 326, 20, 0xF22E1A10);
                r(o, 52, 536, 326, 3, 0xFF6B4628);
                // Пар дыхания у лица (смотрит вправо к двери), исчезает когда держишь воздух
                if (!g.holdingBreath) {
                    float ph = (g.time * 0.8f) % 1f;
                    o.add(DrawCmd.circle(292f + ph * 22f, 608f - ph * 16f, 3.5f + ph * 5f, (((int) (95 * (1f - ph))) << 24) | 0xD8EEFF));
                }
                // Чёткая латунная шкала конечного запаса дыхания над полкой (#34)
                float frac = Math.max(0f, Math.min(1f, g.breathReserve / 100f));
                int barCol = g.breathExhaustT > 0f ? RED : (frac < 0.30f ? 0xFFFF8844 : (g.holdingBreath ? TEAL : BRASS));
                rr(o, 78, 456, 256, 48, 9, WOOD_DARK);
                rrs(o, 78, 456, 256, 48, 9, barCol, 2);
                String bl = g.breathExhaustT > 0f ? "ЗАДЫХАЕШЬСЯ! ШУМ!" : (g.holdingBreath ? "НЕ ДЫШУ · " + (int) Math.ceil(g.breathReserve) + "%" : "ВОЗДУХ · " + (int) Math.ceil(g.breathReserve) + "%");
                tsc(o, bl, 206, 477, 15, barCol);
                rr(o, 92, 486, 228, 10, 4, 0xEE18120E);
                if (frac > 0.01f) rr(o, 92, 486, 228 * frac, 10, 4, barCol);
            }
            return;
        }

        if (g.dodgeT > 0.12f) {
            drawHeroRig(o, wx(g, g.dodgeGhostX), floor, 286f, g.dodgeDir < 0, g.time, g.walkT, 1f, 0.92f, 22f, 0f, -18f, (int) (110 * (g.dodgeT / 0.48f)), false, false, 48f, null);
        }

        // РЕАЛЬНАЯ 4-ФАЗНАЯ АНИМАЦИЯ АТАКИ С ВИДИМЫМ ОРУЖИЕМ В РУКЕ (#32)!
        float lunge = (g.comp < 0 && !g.smoking) ? g.attackOffsetX : (g.attackOffsetX / 1000f * W);
        float armAngle = 22f + (float) Math.sin(g.time * 2.2f) * 2.5f;
        if (g.blockT > 0) armAngle = -28f;
        if (g.attackT > 0) {
            float p = 1f - g.attackT / Math.max(0.01f, g.attackDur);
            if (p < 0.22f) {
                float u = p / 0.22f;
                leanDeg -= 16f * u;
                armAngle = 22f - 160f * u; // замах высоко за плечо (-138°, не закрывает лицо!)
            } else if (p < 0.54f) {
                float u = (p - 0.22f) / 0.32f;
                float snap = (float) Math.sin(u * Math.PI * 0.5f);
                leanDeg += -16f + 44f * snap;
                armAngle = -138f + 152f * snap; // мощная дуга удара -138° -> +14° на уровне груди/головы!
            } else if (p < 0.70f) {
                leanDeg += 28f;
                armAngle = 16f; // фиксация контакта
            } else {
                float u = (p - 0.70f) / 0.30f;
                leanDeg += 28f * (1f - u);
                armAngle = 16f + 6f * u;
            }
        }

        float drawX = Math.max(54f, Math.min(W - 54f, hx + lunge + doorShiftX));
        boolean lit = g.flashlight && g.battery > 0;
        float flick = flashlightFlicker(g);
        boolean warn = g.monsterWarningLevel() > 0f;
        glow(o, drawX, floor - 148, 118, warn ? 0x9CD4FF : 0xFFE9B0, (int) (lit ? 42 * flick : 16));

        // Полоса скорости за оружием в момент удара (дополняет реальный спрайт оружия!)
        if (g.attackT > 0) {
            float p = 1f - g.attackT / Math.max(0.01f, g.attackDur);
            if (p > 0.22f && p < 0.66f) {
                float cx0 = drawX + g.facing * 54f, cy0 = floor - 166f;
                for (int i = 0; i < 6; i++) {
                    double a0 = -1.6 + i * 0.48, a1 = a0 + 0.48;
                    o.add(DrawCmd.line(cx0 + g.facing * (float) (Math.cos(a0) * 112), cy0 + (float) (Math.sin(a0) * 98),
                        cx0 + g.facing * (float) (Math.cos(a1) * 112), cy0 + (float) (Math.sin(a1) * 98), 0x88FFE498, 9 - i));
                }
            }
        }

        String wpn = heroWeaponSprite(g);
        boolean showWpn = (g.attackT > 0 || g.combatActive() || !g.weapon.isEmpty() || g.gun);
        drawHeroRig(o, drawX, floor, 286f * doorScale, g.facing < 0, g.time, g.walkT, g.moveBlend,
            squash, leanDeg, headRot, scarfWave, (int) alpha, deadPose, g.limp, armAngle, showWpn ? wpn : null);

        if (pickupP >= 0.25f && pickupP <= 0.78f && !g.pickupKind.isEmpty()) {
            drawPictogram(o, g.pickupKind.equals("memory") ? "anomaly" : g.pickupKind,
                drawX + g.facing * 42f, floor - 102f - ((pickupP - 0.25f) / 0.53f) * 62f);
        }

        float coldShiver = g.cold > 45f ? (float) Math.sin(g.time * 34f) * (3.0f * (g.cold - 45f) / 55f) : 0f;
        float sway = (g.moveBlend > 0.1f ? (float) Math.sin(g.walkT * Math.PI * 2) * 8f * g.moveBlend : (float) Math.sin(g.time * 2f) * 2f) + coldShiver;
        if (g.attackT <= 0f) lantern(o, drawX - g.facing * 32f * doorScale, floor - 134f * doorScale, sway, lit, flick, warn && lit);

        if (g.muzzleT > 0) {
            float mx = wx(g, g.muzzleX), hxEnd = wx(g, g.muzzleHitX), my = floor - 158f;
            o.add(DrawCmd.line(mx, my, hxEnd, my, 0xEEFFF2C0, 4));
            glow(o, mx, my, 58, 0xFFD94D, 160);
        }
        if (g.blockT > 0) {
            float bx = drawX + g.facing * 66f;
            rr(o, bx - 6, floor - 248, 12, 186, 6, 0xCC9FE4D6);
            tsc(o, "БЛОК", bx, floor - 266, 18, TEAL);
        }
        if (badge != null) tsc(o, badge, drawX, floor - 306, 22, GOLD);
    }

    static void play(Game g, List<DrawCmd> o) {
        boolean comp = g.comp >= 0;
        float floor = g.smoking ? FLOOR_SMOKE : (comp ? FLOOR_COMP : FLOOR_CORR);
        Game.Wagon w = g.cur();

        if (g.smoking) smokingRoom(g, o);
        else if (comp) compartment(g, o);
        else corridor(g, o, w);

        // Находки (сдержанные, без гигантских медальонов)
        if (w != null && !g.smoking) {
            for (Game.Loot l : w.loot) {
                if (l.taken || l.comp != g.comp) continue;
                float x = wx(g, l.x);
                if (x < -80 || x > W + 80) continue;
                float bob = (float) Math.sin(g.time * 3.8f + l.x) * 4f;
                glow(o, x, 540 + bob, 44, 0xFFC878, 72);
                o.add(DrawCmd.circle(x, 540 + bob, 23, WOOD_DARK));
                rrs(o, x - 23, 517 + bob, 46, 46, 23, BRASS_BRIGHT, 2);
                drawPictogram(o, l.kind.equals("memory") ? "anomaly" : l.kind, x, 540 + bob);
            }
        }

        // Ночь и темнота
        if (!g.smoking) {
            float nd = g.nightDepth();
            if (nd > 0.08f) r(o, 0, 68, W, H - 68, (((int) (nd * 44)) << 24) | 0x040A16);
            if (!(g.flashlight && g.battery > 0)) {
                int darkA = g.weather == Game.W_TUNNEL ? 0xB8 : ((w != null && w.anomaly == 3) ? 0xAA : 0x94);
                r(o, 0, 68, W, H - 68, (darkA << 24) | 0x000008);
                glow(o, wx(g, g.displayPx), floor - 140, 102, 0xA8C8E8, 34);
            } else if (w != null && w.anomaly == 3) r(o, 0, 68, W, H - 68, 0x4800000C);

            boolean lanternSpill = (g.mState == Game.M_WARNING && g.mStateT < 3.6f)
                || (g.mWagon == g.wagon && g.mState >= Game.M_ENTER && g.mLoc != g.comp && g.mState != Game.M_LEAVE);
            if (lanternSpill) {
                float spillX = comp ? 1140f : (g.px > g.centerWorldX() ? 70f : W - 70f);
                float spillDir = comp ? -1f : (g.px > g.centerWorldX() ? 1f : -1f);
                float pSp = 0.65f + 0.35f * (float) Math.sin(g.time * 6.5f);
                glow(o, spillX, floor - 140f, 200f, 0x9CD4FF, (int) (85 * pSp));
                for (int si = 1; si <= 3; si++) {
                    o.add(DrawCmd.ellipse(spillX + spillDir * si * 64f, floor - 115f, si * 58f, si * 34f, (((int) (26 * pSp)) << 24) | 0xFFCC78));
                }
            }
        }

        // Враги
        if (w != null && !g.smoking) {
            for (Game.Enemy e : w.enemies) {
                if (e.loc != g.comp || e.sleeping || e.disguised || e.onRack) continue;
                if (e.dead && e.deathT <= 0) continue;
                float x = wx(g, e.x);
                if (x < -140 || x > W + 140) continue;
                float baseH = g.scenario == 2 ? 236f : 288f;
                int aState = e.dead ? Game.E_DEATH : e.animState;
                float sT = e.dead ? e.deathT : e.stateT;

                if (!e.dead && e.flashT > 0) {
                    o.add(DrawCmd.circle(x, floor - baseH * 0.5f, 88, 0x55FF4030));
                }
                if (!e.dead && e.animState == Game.E_WINDUP) {
                    o.add(DrawCmd.circle(x, floor - baseH * 0.5f, 108, 0x48FF4030));
                    rrs(o, x - 64, floor - baseH - 18, 128, baseH + 16, 12, GOLD, 3);
                }
                drawEnemyRig(o, g.scenario, aState, x, floor, baseH, e.facing < 0, g.time, e.walkPhase, sT, 1f, e.moveBlend, e.guardT > 0f);

                if (!e.dead) {
                    rr(o, x - 58, floor - baseH - 28, 116, 14, 5, WOOD_DARK);
                    rr(o, x - 56, floor - baseH - 26, 112 * Math.max(0, e.hp / e.maxHp), 10, 4, 0xFFE84848);
                    rrs(o, x - 58, floor - baseH - 28, 116, 14, 5, BRASS, 1);
                    tsc(o, "" + (int) Math.ceil(Math.max(0, e.hp)), x, floor - baseH - 36, 18, TEXT);
                    if (e.animState == Game.E_WINDUP) {
                        rr(o, x - 66, floor - baseH - 76, 132, 30, 7, BTN_ATK);
                        rrs(o, x - 66, floor - baseH - 76, 132, 30, 7, GOLD, 2);
                        tsc(o, "ЗАМАХ · КОНТР!", x, floor - baseH - 54, 15, GOLD);
                    } else if (e.guardT > 0f) {
                        tsc(o, "ЩИТ", x, floor - baseH - 56, 16, ICE);
                    }
                }
            }
        }

        // Контролёр
        if (!g.smoking && g.mWagon == g.wagon && g.mLoc == g.comp && g.mState >= Game.M_ENTER) {
            float x = wx(g, g.mX);
            if (x > -180 && x < W + 180) {
                float h = 362f;
                glow(o, x, floor - h * 0.5f, 165, 0x0A162E, 100);
                drawConductorRig(o, x, floor, h, g.mFacing < 0, g.time, g.mWalkPhase, g.mState, g.mStateT, 255, g.sc().accent, g.mMoveBlend);
                String mLbl = g.mState == Game.M_LEAVE ? "ОН УХОДИТ..."
                    : (g.mState == Game.M_WINDUP ? "ЗАМАХ! УКЛОНЯЙСЯ!"
                    : (g.mState == Game.M_SEARCH ? "ОН ИЩЕТ ПОД ПОЛКОЙ..." : "ОН · билет не пробит"));
                float tx = Math.max(200f, Math.min(W - 220f, x));
                rr(o, tx - 134, 130, 268, 32, 7, BTN_ATK);
                rrs(o, tx - 134, 130, 268, 32, 7, RED, 2);
                tsc(o, mLbl, tx, 153, 16, TEXT);
            }
        }

        // Герой
        float hx = wx(g, g.displayPx);
        hero(g, o, hx, floor);

        // Конус фонаря с пылинками
        if (g.flashlight && g.battery > 0 && !g.hidden && g.hideDir == 0 && !g.smoking) {
            float flick = flashlightFlicker(g);
            boolean warn = g.monsterWarningLevel() > 0f;
            int coneRgb = warn ? 0xB8DCFF : 0xFFDC96;
            float shiverY = g.cold > 45f ? (float) Math.sin(g.time * 32f) * 3.5f : 0f;
            float fx = hx + g.facing * 44f, fy = floor - 140f + shiverY;
            for (int i = 5; i >= 1; i--) {
                o.add(DrawCmd.ellipse(fx + g.facing * i * 50f, fy + 4, i * 72f, i * 42f, (((int) ((26 - i * 3) * flick)) << 24) | coneRgb));
            }
            for (int di = 0; di < 8; di++) {
                float dist = 34f + ((g.time * 18f + di * 37f) % 240f);
                float spread = (float) Math.sin(g.time * 1.9f + di * 2.1f) * (10f + dist * 0.14f);
                int da = (int) ((140 * flick) * (1f - dist / 280f));
                if (da > 10) r(o, fx + g.facing * dist, fy + spread, 2.5f, 2.5f, (da << 24) | coneRgb);
            }
        }

        // Направленные звуковые волны (#9)
        if (g.soundCueT > 0f) {
            float sa = Math.min(1f, g.soundCueT / 0.8f);
            int scA = ((int) (225 * sa) << 24) | (g.soundCueColor & 0xFFFFFF);
            float cxW = g.soundCueDir < 0 ? 48f : (g.soundCueDir > 0 ? W - 48f : 640f);
            float cyW = g.soundCueDir == 0 ? 190f : 368f;
            for (int ri = 1; ri <= 2; ri++) {
                float pulse = ((g.time * 2.4f + ri * 0.5f) % 1f);
                float rad = 18f + pulse * 40f;
                rrs(o, cxW - rad, cyW - rad, rad * 2, rad * 2, rad, (((int) (180 * sa * (1f - pulse))) << 24) | (g.soundCueColor & 0xFFFFFF), 3);
            }
            if (!g.soundCueLabel.isEmpty()) {
                float lx = g.soundCueDir < 0 ? 156f : (g.soundCueDir > 0 ? W - 156f : 640f);
                rr(o, lx - 114, cyW - 17, 228, 32, 7, ((int) (225 * sa) << 24) | 0x1A110B);
                rrs(o, lx - 114, cyW - 17, 228, 32, 7, scA, 2);
                tsc(o, g.soundCueLabel, lx, cyW + 5, 15, scA);
            }
        }

        float warnLvl = g.monsterWarningLevel();
        if (warnLvl > 0f && !g.smoking) {
            vignetteTint(o, (int) ((35 + 48 * warnLvl) * (0.65f + 0.35f * (float) Math.sin(g.time * 7.5f))), 0x0E2A48);
        }
        // Пульс удушья по краям экрана (#34)!
        if (g.hidden && (g.breathExhaustT > 0f || (g.holdingBreath && g.breathReserve < 35f))) {
            int redA = g.breathExhaustT > 0f ? 85 : (int) ((1f - g.breathReserve / 35f) * 65 * (0.6f + 0.4f * (float) Math.sin(g.time * 12f)));
            vignetteTint(o, redA, 0x8A1010);
        }

        dust(g, o);
        vignette(o, g.smoking ? 54 : 78);
        if (g.hurtT > 0) r(o, 0, 0, W, H, ((int) (78 * Math.min(1f, g.hurtT / 0.45f)) << 24) | 0xAA1111);

        for (Game.Particle pt : g.particles) {
            o.add(DrawCmd.circle(wx(g, pt.x), pt.y, pt.size, (((int) (255 * Math.min(1f, pt.t / Math.max(0.1f, pt.maxT)))) << 24) | (pt.color & 0xFFFFFF)));
        }
        for (Game.FlyingIcon fi : g.flyingIcons) {
            float p = Math.min(1f, fi.t / Math.max(0.05f, fi.dur));
            float ep = 1f - (1f - p) * (1f - p);
            float fx = fi.sx + (fi.ex - fi.sx) * ep;
            float fy = fi.sy + (fi.ey - fi.sy) * ep - (float) Math.sin(p * Math.PI) * 90f;
            o.add(DrawCmd.circle(fx, fy, 22, WOOD_DARK));
            rrs(o, fx - 22, fy - 22, 44, 44, 22, GOLD, 2);
            drawPictogram(o, fi.kind.equals("memory") ? "anomaly" : fi.kind, fx, fy);
        }
        for (Game.FloatText f : g.floats) {
            tsc(o, f.text, wx(g, f.x), f.y, 28, (((int) (255 * Math.min(1f, f.t / 0.5f))) << 24) | (f.color & 0xFFFFFF));
        }

        hud(g, o);
    }

    public static String objective(Game g) {
        if (g.state != Game.PLAY && g.state != Game.EVENT) return "";
        if (g.hidden) {
            if (g.mWagon == g.wagon && g.mLoc == g.comp && g.mState >= Game.M_ENTER && g.mState != Game.M_LEAVE)
                return "ОН РЯДОМ! Жми НЕ ДЫШАТЬ и следи за запасом воздуха!";
            return "Под полкой. Следи за полоской воздуха. Справа — ВЫЛЕЗТИ.";
        }
        if (g.mState == Game.M_WARNING && !g.smoking) return "ФОНАРЬ МИГАЕТ — ОН ИДЁТ! Прячься в купе под полку, туши свет.";
        if (g.mWagon == g.wagon && g.mLoc == g.comp && g.mState >= Game.M_ENTER && g.mState != Game.M_LEAVE)
            return "ОН В ВАГОНЕ! Уклоняйся или беги в купе под полку!";
        if (g.smoking) return "Курилка · безопасно и сохранено. Вправо — вагон " + g.smokeRightWagon + ".";
        if (g.combatActive()) return "БОЙ! Бей в ЗАМАХ врага для КОНТР.удара! Уклон/Хлопок — слева.";
        if (g.comp >= 0) return "Купе " + (g.comp + 1) + ". Главная кнопка — справа. Выход — справа.";
        Game.Wagon w = g.cur();
        if (w != null && w.locked && !w.unlocked) return g.keys > 0 ? "Есть ключ! Иди вправо и открой тамбур." : "Тамбур закрыт — найди ключ в одном из купе.";
        if (g.wagonsPassed == 0) return "Иди вправо к локомотиву. У любой из 8 дверей — ВОЙТИ.";
        return "";
    }

    static void brassGauge(List<DrawCmd> o, float x, float y, float w, float dispFrac, float ghostFrac, int fill, String label) {
        rr(o, x, y, w, 28, 6, 0xF2120B07);
        float gw = w * Math.max(0f, Math.min(1f, ghostFrac));
        if (gw > 4) rr(o, x, y, gw, 28, 6, 0x99FFE8CC);
        float fw = w * Math.max(0f, Math.min(1f, dispFrac));
        if (fw > 4) rr(o, x, y, fw, 28, 6, fill);
        rrs(o, x, y, w, 28, 6, BRASS, 2);
        tsc(o, label, x + w / 2f, y + 20, 16, TEXT);
    }

    // Чистый минималистичный HUD из дерева и латуни (#26 — убрано всё неинформативное!).
    static void hud(Game g, List<DrawCmd> o) {
        r(o, 0, 0, W, 68, WOOD_DARK);
        o.add(DrawCmd.line(0, 68, W, 68, BRASS, 2));

        // 1. Номер вагона / купе
        String loc = g.smoking ? ("КУР. " + g.smokeLeftWagon + "-" + g.smokeRightWagon)
            : ("ВАГ. " + g.wagon + (g.comp >= 0 ? " · К" + (g.comp + 1) : ""));
        rr(o, 12, 10, 152, 48, 8, WOOD_MID);
        rrs(o, 12, 10, 152, 48, 8, BRASS_BRIGHT, 2);
        tsc(o, loc, 88, 42, 19, GOLD);

        // 2. Только информативные шкалы: ЗД, РАСС, Батарейка (+ Силы ТОЛЬКО в бою/расходе!)
        brassGauge(o, 174, 20, 160, g.dispHp / 100f, g.ghostHp / 100f, 0xFFC93E36, "ЗД " + (int) Math.ceil(Math.max(0, g.hp)));
        brassGauge(o, 344, 20, 160, g.dispSanity / 100f, g.dispSanity / 100f, 0xFF7B5EA8, "РАСС " + (int) Math.ceil(Math.max(0, g.sanity)));

        // Значок батареи + шкала заряда + запас
        int bx = 516;
        rrs(o, bx, 21, 26, 24, 3, g.battery < 25f ? RED : GOLD, 2);
        r(o, bx + 26, 27, 4, 12, g.battery < 25f ? RED : GOLD);
        r(o, bx + 3, 24, 20 * Math.max(0f, Math.min(1f, g.dispBattery / 100f)), 18, g.battery < 25f ? RED : GOLD);
        brassGauge(o, bx + 36, 20, 146, g.dispBattery / 100f, g.dispBattery / 100f,
            g.battery < 25f ? 0xFFC94B30 : 0xFFB88424, (int) Math.ceil(Math.max(0, g.battery)) + "% · x" + g.batteries);

        float nextX = 710f;
        if (g.combatActive() || g.stamina < 94f) {
            brassGauge(o, nextX, 20, 134, g.dispStamina / 100f, g.dispStamina / 100f, 0xFF479452, "СИЛЫ " + (int) Math.ceil(g.stamina));
            nextX += 144f;
        }
        // Значки ключей / оружия — ПОЯВЛЯЮТСЯ только когда они реально есть!
        if (g.keys > 0 && nextX < 920f) {
            rr(o, nextX, 18, 72, 32, 6, WOOD_MID); rrs(o, nextX, 18, 72, 32, 6, GOLD, 2);
            tsc(o, "КЛ:" + g.keys, nextX + 36, 40, 15, GOLD); nextX += 80f;
        }
        if (g.gun && g.ammo > 0 && nextX < 920f) {
            rr(o, nextX, 18, 78, 32, 6, WOOD_MID); rrs(o, nextX, 18, 78, 32, 6, BRASS_BRIGHT, 2);
            tsc(o, "П:" + g.ammo, nextX + 39, 40, 15, TEXT); nextX += 86f;
        }

        // Индикатор Контролёра ПОЯВЛЯЕТСЯ ТОЛЬКО при тревоге (никакой пустой плашки "ТИХО" #26!)
        if (!g.smoking && (g.mState == Game.M_WARNING || (g.mState >= Game.M_ENTER && g.mState != Game.M_LEAVE))) {
            boolean here = g.mState >= Game.M_ENTER;
            rr(o, 886, 12, 180, 44, 8, here ? BTN_ATK : 0xF0122A44);
            rrs(o, 886, 12, 180, 44, 8, here ? RED : ICE, 2);
            tsc(o, here ? "! В ВАГОНЕ" : "! ОН БЛИЗКО", 976, 40, 17, here ? RED : ICE);
        }

        // ЕДИНСТВЕННАЯ строка-подсказка / тост / чувство (y=74..108 — никогда две стопкой!).
        if (g.state == Game.PLAY) {
            String line = ""; int lCol = GOLD; int bCol = BRASS;
            if (g.msgT > 0f && !g.message.isEmpty()) { line = g.message; lCol = TEXT; bCol = GOLD; }
            else if (g.bannerT > 0f && !g.banner.isEmpty()) { line = g.banner; lCol = GOLD; bCol = BRASS; }
            else {
                String obj = objective(g);
                if (!obj.isEmpty()) { line = obj; lCol = g.mState == Game.M_WARNING ? ICE : GOLD; bCol = g.mState == Game.M_WARNING ? ICE : BRASS; }
                else { String sc = g.senseCue(); if (!sc.isEmpty()) { line = sc; lCol = g.senseColor(); bCol = lCol; } }
            }
            if (!line.isEmpty()) {
                rr(o, 110, 74, 1060, 34, 8, WOOD_DARK);
                rrs(o, 110, 74, 1060, 34, 8, bCol, 2);
                tsc(o, line, 640, 97, fitFont(line, 1030, 17, 13), lCol);
            }
            // Активные травмы (только когда есть!)
            List<String> pills = new ArrayList<>();
            List<Integer> pCols = new ArrayList<>();
            if (g.bleeding) { pills.add("КРОВЬ"); pCols.add(RED); }
            if (g.limp) { pills.add("ХРОМОТА"); pCols.add(0xFFFF9A5C); }
            if (g.hurtHand) { pills.add("РУКА"); pCols.add(0xFFFF9A5C); }
            if (g.cold > 50f) { pills.add("ХОЛОД"); pCols.add(ICE); }
            if (g.hunger > 60f) { pills.add("ГОЛОД"); pCols.add(BRASS); }
            float pxPill = 14f;
            for (int pi = 0; pi < pills.size(); pi++) {
                String lbl = pills.get(pi);
                float pw = lbl.length() * 11f + 22f;
                int pc = pCols.get(pi);
                rr(o, pxPill, 116, pw, 28, 6, WOOD_DARK);
                rrs(o, pxPill, 116, pw, 28, 6, pc, 2);
                tsc(o, lbl, pxPill + pw * 0.5f, 136, 14, pc);
                pxPill += pw + 8f;
            }
        }
    }

    // ---------- Экраны меню и модальные окна из дерева и латуни ----------
    static void menu(Game g, List<DrawCmd> o) {
        img(o, "bg_menu", 0, 0, W, H, false, 255);
        r(o, 0, 0, W, H, 0x48080503);
        snow(g, o, 55, 0, 0, W, H, 52f, 130);
        glow(o, 210, 495, 135, 0xFFE9B0, 62);
        drawHeroRig(o, 210, 672, 338, false, g.time, 0f, false, 1f, 0f, 0f, (float) Math.sin(g.time * 2.1f) * 6f, 255, false);
        glow(o, 1070, 455, 165, 0xFFBE5A, 92);
        drawConductorRig(o, 1070, 672, 412, true, g.time, 0f, Game.M_COOLDOWN, 0f, 248, g.sc().accent);
        vignette(o, 112);
        img(o, "logo", 340, 18, 600, 167, false, 255);
        rr(o, 280, 198, 720, 48, 10, WOOD_DARK);
        rrs(o, 280, 198, 720, 48, 10, BRASS_BRIGHT, 2);
        tser(o, "Он уже пробил твой билет. Дойди до локомотива.", 640, 230, 24, TEXT, true);
    }

    static void settingsModal(Game g, List<DrawCmd> o) {
        img(o, "bg_menu", 0, 0, W, H, false, 255);
        r(o, 0, 0, W, H, 0xC8080503);
        drawWoodPanel(o, 320, 88, 640, 580, 16, BRASS_BRIGHT);
        tser(o, "НАСТРОЙКИ", 640, 152, 42, GOLD, true);
        if (g.msgT > 0) tsc(o, g.message, 640, 648, 18, GOLD);
    }

    static void help(Game g, List<DrawCmd> o) {
        img(o, "bg_menu", 0, 0, W, H, false, 255);
        r(o, 0, 0, W, H, 0xCC080503);
        drawWoodPanel(o, 180, 88, 920, 514, 16, BRASS_BRIGHT);
        tser(o, "КАК ИГРАТЬ", 640, 146, 44, GOLD, true);
        String[] lines = {
            "Цель — пройти длинные вагоны (8 купе) до локомотива.",
            "Держи палец справа — идти вперёд, слева — назад.",
            "В игре всегда только 3 кнопки: ПАУЗА, Свет/Уклон. и Главная.",
            "Удар во время ЗАМАХА врага — КОНТР.! (1.65x урон + оглушение).",
            "Фонарь нервно мигает? Это ОН — прячься под полку и туши свет!",
            "Под полкой следи за воздухом: на нуле ты шумно вдохнёшь."
        };
        float y = 216;
        for (String s : lines) { ts(o, "•  " + s, 232, y, 24, TEXT); y += 60; }
    }

    static void journal(Game g, List<DrawCmd> o) {
        img(o, "bg_menu", 0, 0, W, H, false, 255);
        r(o, 0, 0, W, H, 0xD8080503);
        vignette(o, 100);
        tser(o, "ЖУРНАЛ ПРОВОДНИКА", 640, 72, 44, GOLD, true);
        tsc(o, "Твой билет из пяти обрывков одной жизни", 640, 108, 20, DIM);
        String[] shortNames = {"Ветеран", "Жена", "Дочь", "Машинист", "Свой труп"};
        for (int i = 0; i < 5; i++) {
            float bx = 40 + i * 244;
            boolean wDone = g.meta.scenarioWin[i];
            rr(o, bx, 130, 228, 60, 8, wDone ? BTN_ACT : WOOD_MID);
            rrs(o, bx, 130, 228, 60, 8, wDone ? GREEN : BRASS, 2);
            tsc(o, shortNames[i], bx + 114, 156, 20, TEXT);
            tsc(o, "память " + g.meta.truth[i] + "/5" + (wDone ? " · +" : ""), bx + 114, 180, 16, wDone ? GREEN : GOLD);
        }
        tsc(o, "Обрывков билета: " + g.meta.tickets + "    Забегов: " + g.meta.runs + "    Побед: " + g.meta.wins + "    Смертей: " + g.meta.deaths, 640, 224, 22, GOLD);
        if (g.meta.lastDeathWagon > 0) tsc(o, "Поезд помнит гибель у вагона " + g.meta.lastDeathWagon + " · уроков: " + g.meta.learnedHints.size(), 640, 256, 18, TEAL);
        if (g.msgT > 0) {
            rr(o, 320, 622, 920, 64, 10, WOOD_DARK); rrs(o, 320, 622, 920, 64, 10, GOLD, 2);
            tsc(o, g.message, 780, 662, 20, GOLD);
        }
    }

    static void pauseModal(Game g, List<DrawCmd> o) {
        r(o, 0, 0, W, H, 0xC8050302);
        drawWoodPanel(o, 320, 72, 640, 548, 16, BRASS_BRIGHT);
        tser(o, "ПАУЗА", 640, 128, 40, GOLD, true);
        String body = "ЗД " + (int) Math.ceil(g.hp) + " · РАСС " + (int) Math.ceil(g.sanity) + " · БАТ " + (int) Math.ceil(g.battery) + "% · Еда " + g.food + " · Леч " + g.med;
        tsc(o, body, 640, 158, 16, g.bleeding ? RED : DIM);
    }

    static void backpackModal(Game g, List<DrawCmd> o) {
        r(o, 0, 0, W, H, 0xCC050302);
        drawWoodPanel(o, 110, 82, 1060, 578, 16, BRASS_BRIGHT);
        tser(o, "РЮКЗАК И НАВЫКИ", 640, 140, 38, GOLD, true);
        String status = "Холод " + (int) g.cold + "% · Голод " + (int) g.hunger + "%" + (g.bleeding ? " · КРОВЬ!" : "") + (g.limp ? " · ХРОМОТА" : "") + (g.hurtHand ? " · РУКА" : "");
        tsc(o, status, 640, 166, 16, g.bleeding ? RED : TEAL);
        if (g.msgT > 0) tsc(o, g.message, 640, 536, fitFont(g.message, 980, 19, 14), GOLD);
    }

    static void dialogueModal(Game g, List<DrawCmd> o) {
        r(o, 0, 0, W, H, 0xB8060402);
        Game.Wagon w = g.cur();
        if (w == null || g.activeNpcComp < 0 || w.npcIdx[g.activeNpcComp] < 0) return;
        Content.NpcDef npc = Content.SCENARIO_NPCS[g.scenario][w.npcIdx[g.activeNpcComp]];
        // Живой покачивающийся портрет говорящего NPC слева
        float nbob = (float) Math.sin(g.time * 2.4f) * 4f;
        glow(o, 192, 420, 130, 0xFFCC78, 52);
        imgRot(o, "npc_" + npc.spriteIdx, 82, 224 + nbob, 220f, 360f, false, 255, (float) Math.sin(g.time * 1.5f) * 2.2f, 192f, 584f);
        // Деревянно-пергаментное окно диалога справа
        drawWoodPanel(o, 328, 128, 880, 322, 16, BRASS_BRIGHT);
        tser(o, npc.name, 368, 182, 34, GOLD, false);
        t(o, npc.role, 368, 212, 19, DIM);
        rr(o, 356, 228, 824, 196, 10, PARCH);
        rrs(o, 356, 228, 824, 196, 10, BRASS_DARK, 2);
        wrapInk(o, g.dialogueText, 384, 272, 23, INK_BODY, 48, 32);
    }

    static void noteScroll(Game g, List<DrawCmd> o) {
        r(o, 0, 0, W, H, 0xC4050302);
        float p = Math.max(0f, Math.min(1f, g.noteAnim));
        float ease = 1f - (1f - p) * (1f - p) * (1f - p);
        float sw = 740f, sh = 52f + 448f * ease;
        float sx0 = 640f - sw / 2f, sy0 = 338f - sh / 2f;
        img(o, "paper_scroll", sx0, sy0, sw, sh, false, 255);
        if (ease > 0.38f) {
            int a = (int) (255 * Math.min(1f, (ease - 0.38f) / 0.50f));
            o.add(DrawCmd.textSerif(safeText(g.noteTitle), 640, sy0 + 102, 32, (a << 24) | (INK & 0xFFFFFF), true, true));
            o.add(DrawCmd.line(sx0 + 90, sy0 + 118, sx0 + sw - 90, sy0 + 118, (a << 24) | 0x7A5430, 2));
            wrapInk(o, g.noteBody, sx0 + 78, sy0 + 158, 22, (a << 24) | (INK_BODY & 0xFFFFFF), 42, 30);
        }
    }

    static void intro(Game g, List<DrawCmd> o) {
        img(o, "bg_compartment", 0, 0, W, H, false, 255);
        r(o, 0, 0, W, H, 0xA4080503);
        glow(o, 185, 480, 130, 0xFFE9B0, 58);
        drawHeroRig(o, 185, 664, 330, false, g.time, 0f, false, 1f, 0f, 0f, 4f, 255, false);
        vignette(o, 100);
        drawWoodPanel(o, 340, 72, 860, 470, 16, g.sc().accent);
        tser(o, g.sc().title, 770, 130, 42, g.sc().accent, true);
        tsc(o, g.sc().hero, 770, 170, 22, DIM);
        wrap(o, g.sc().intro, 388, 224, 23, TEXT, 54, 34);
        tsc(o, "Старт: вагон " + g.startWagon + " из " + Game.WAGONS + ". Цель — локомотив, вагон 1.", 770, 474, 22, GOLD);
        tsc(o, "С собой: " + g.sc().startItem, 770, 512, 20, DIM);
    }

    static void event(Game g, List<DrawCmd> o) {
        if (g.endingChoice || g.trueEnding) {
            img(o, "bg_locomotive", 0, 0, W, H, false, 255);
            r(o, 0, 0, W, H, 0x5504060A);
            snow(g, o, 35, 640, 60, 620, 320, 78f, 110);
        } else r(o, 0, 0, W, H, 0xDD060402);
        drawWoodPanel(o, 290, 92, 940, 344, 16, g.sc().accent);
        tser(o, g.currentEvent.title, 760, 160, 42, g.sc().accent, true);
        wrap(o, g.currentEvent.text, 340, 224, 25, TEXT, 48, 36);
        glow(o, 150, 480, 125, 0xFFE9B0, 62);
        drawHeroRig(o, 150, 668, 336, false, g.time, 0f, false, 1f, 0f, 0f, 3f, 255, false);
    }

    static void end(Game g, List<DrawCmd> o) {
        img(o, g.won ? "bg_locomotive" : "bg_menu", 0, 0, W, H, false, 255);
        r(o, 0, 0, W, H, 0xB4080503);
        if (g.won) {
            glow(o, 185, 480, 130, 0xFFE9B0, 72);
            drawHeroRig(o, 185, 668, 345, false, g.time, 0f, false, 1f, 0f, 0f, 4f, 255, false);
        } else {
            drawHeroRig(o, 168, 668, 252, false, g.time, 0f, false, 0.78f, -14f, -12f, 0f, 240, true);
            glow(o, 1088, 445, 160, 0xFFBE5A, 92);
            drawConductorRig(o, 1088, 668, 412, true, g.time, 0f, Game.M_COOLDOWN, 0f, 248, g.sc().accent);
        }
        vignette(o, 110);
        float px0 = g.won ? 320f : 292f, pw = g.won ? 860f : 636f;
        drawWoodPanel(o, px0, 70, pw, 474, 16, g.won ? GOLD : RED);
        tser(o, g.endTitle, px0 + pw / 2f, 136, g.won ? 46 : 36, g.won ? GOLD : RED, true);
        wrap(o, g.endText, px0 + 38, 192, g.won ? 25 : 21, TEXT, g.won ? 44 : 35, g.won ? 34 : 29);
        if (!g.won && g.lastDeathLesson != null && !g.lastDeathLesson.isEmpty()) {
            rr(o, px0 + 24, 326, pw - 48, 116, 10, PARCH);
            rrs(o, px0 + 24, 326, pw - 48, 116, 10, BRASS_DARK, 2);
            tc(o, "УРОК ПОЕЗДА:", px0 + pw / 2f, 353, 17, INK);
            wrapInk(o, g.lastDeathLesson, px0 + 40, 382, 18, INK_BODY, 46, 23);
        }
        tsc(o, "Вагонов: " + g.wagonsPassed + "   ·   Память: " + g.memories + "/5   ·   Обрывков: +" + g.ticketsEarned, px0 + pw / 2f, 474, 21, GOLD);
        tsc(o, g.won ? "Поезд остановлен. История сохранена." : "Рюкзак и журнал ждут тебя.", px0 + pw / 2f, 514, 19, DIM);
    }
}
