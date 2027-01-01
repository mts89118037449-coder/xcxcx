package com.danil.trainhorror;

import java.util.*;

// Отрисовка 1280x720. Один источник правды для телефона (Canvas) и превью (RenderDump/PIL).
// Пакет полировки 1.0+10 (зрение −10, единая система кнопок, реальные двери, скелетные риги):
// - Все кнопки непрозрачные, контрастные, с яркой рамкой, пиктограммой и крупной подписью.
// - Правая зона действий фиксирована (x=806..1266): "СВЕТ", "УКЛОН.", "ОГОНЬ", "БИТЬ"/"НЕ ДЫШАТЬ" и главная кнопка.
// - Над врагом только HP-бар и урон — НИКАКИХ плавающих кнопок.
// - Коридор полноширинный bg_corridor.png с 4 одинаковыми сдвижными дверями door_leaf.png на Game.DOOR_X.
// - Артикулированные риги героя, Контролёра и всех 5 уникальных монстров без скольжения ног.
// - Анимированный разворачивающийся свиток paper_scroll.png для записок и журнала в игре.
public class Render {
    public static final int W = 1280, H = 720;
    static final int TEXT = 0xFFF7F2E8, DIM = 0xFFD8D0C0, RED = 0xFFFF6E64, GREEN = 0xFF7CE08A,
        GOLD = 0xFFFFC95C, AMBER = 0xFFD9A44A, TEAL = 0xFF9FE4D6, ICE = 0xFFA8D8FF,
        INK = 0xFF2B1810, INK_BODY = 0xFF382318, PANEL = 0xF210151E,
        BTN = 0xF21E2634, BTN_HI = 0xF8334157, BTN_DIS = 0xE6161B23,
        BTN_GOLD = 0xF53B2B12, BTN_GOLD_HI = 0xFA5A421B,
        BTN_ACT = 0xF51A3E2A, BTN_ACT_HI = 0xFA265A3D,
        BTN_ATK = 0xF5541C1C, BTN_ATK_HI = 0xFA782626;

    // Геометрия коридора (bg_corridor.png 768x432 -> 1280x720, полная ширина 0..1280).
    static final float FLOOR_CORR = 636f, FLOOR_COMP = 640f, FLOOR_SMOKE = 640f;
    static final float DOOR_W_CORR = 138f, DOOR_TOP_CORR = 291f, DOOR_H_CORR = 345f;

    // Пропорции очищенных спрайтов (из tools/rig_sprites.py).
    static final float HERO_RATIO = 136f / 211f;
    static final float COND_RATIO = 162f / 292f;
    static final int[] ENEMY_SPRITE = {2, 3, 1, 0, 4}; // сценарии: 0 солдат, 1 жена, 2 дочь, 3 пассажир, 4 двойник
    static final float[] ENEMY_RATIO = {164f / 248f, 102f / 196f, 156f / 256f, 176f / 268f, 132f / 252f};

    // Точные размеры нарезанных частей рига (px в исходном спрайте):
    // {refW, refH, neck, hip, split, ov, legOv}
    static final float[][] ENEMY_RIG = {
        {164f, 248f, 52f, 143f, 78f, 6f, 12f}, // e0 passenger
        {102f, 196f, 54f, 121f, 51f, 6f, 10f}, // e1 daughter
        {156f, 256f, 48f, 145f, 73f, 6f, 12f}, // e2 soldier
        {176f, 268f, 50f, 144f, 91f, 7f, 16f}, // e3 bride/wife
        {132f, 252f, 47f, 143f, 63f, 6f, 12f}, // e4 older self
    };

    // Убирает глифы, отсутствующие в DroidSans.ttf.
    static String safeText(String s) {
        if (s == null) return "";
        return s.replace("←", "<").replace("→", ">").replace("↔", "-")
                .replace("✓", "+").replace("✕", "x").replace("↑", "^");
    }

    public static class Btn {
        public String id, label;
        public float x, y, w, h;
        public boolean draw = true, disabled = false;
        public int style = 0; // 0=std, 1=gold, 2=danger/atk, 3=safe/active, 4=compact
        public Btn(String i, String l, float x, float y, float w, float h) {
            id = i; label = l; this.x = x; this.y = y; this.w = w; this.h = h;
        }
        public Btn style(int s) { this.style = s; return this; }
        public Btn disabled(boolean d) { this.disabled = d; return this; }
        public boolean hit(float px, float py) { return px >= x && px <= x + w && py >= y && py <= y + h; }
    }

    // Единый источник правды для кнопок и касаний (ноль невидимых зон, ноль пересечений).
    public static List<Btn> buttons(Game g) {
        List<Btn> b = new ArrayList<>();
        if (g.state == Game.MENU) {
            if (g.hasActiveRun) {
                b.add(new Btn("continue", "ПРОДОЛЖИТЬ", 420, 316, 440, 82).style(1));
                b.add(new Btn("start", "НОВЫЙ ЗАБЕГ", 420, 412, 440, 82));
                b.add(new Btn("help", "КАК ИГРАТЬ", 420, 508, 440, 82));
            } else {
                b.add(new Btn("start", "НОВЫЙ ЗАБЕГ", 420, 356, 440, 88).style(1));
                b.add(new Btn("help", "КАК ИГРАТЬ", 420, 462, 440, 88));
            }
            b.add(new Btn("journal", "ЖУРНАЛ", W - 208, 16, 192, 54).style(4));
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
        } else if (g.state == Game.END) {
            b.add(new Btn("retry", "ЗАНОВО", 300, 568, 320, 84).style(1));
            b.add(new Btn("menu", "В МЕНЮ", 660, 568, 320, 84));
        } else if (g.state == Game.PAUSE) {
            // Единое окно: Рюкзак, Навыки, Настройки и Самопроверка (в меню допускается >3 кнопок).
            // Левая колонка: Рюкзак и выживание (x=104, w=486).
            b.add(new Btn("food", "ЕДА (" + g.food + ") · +ЗД и сытость", 104, 154, 486, 62)
                .disabled(g.food <= 0));
            b.add(new Btn("med", "ЛЕКАРСТВО (" + g.med + ") · кровь/хромота", 104, 226, 486, 62)
                .disabled(g.med <= 0));
            b.add(new Btn("battery", "БАТАРЕЙКА (" + g.batteries + ") · +45%", 104, 298, 486, 62)
                .style(g.battery < 25f && g.batteries > 0 ? 1 : 0)
                .disabled(g.batteries <= 0 || g.battery >= 95f));
            b.add(new Btn("tool", g.toolUseLabel(), 104, 370, 486, 62)
                .style(!g.tool.isEmpty() ? 1 : 0).disabled(g.tool.isEmpty()));
            b.add(new Btn("listen", "СЛУШАТЬ", 104, 446, 154, 64)
                .style(g.listenT > 0 ? 3 : 4).disabled(!g.meta.verbs[0]));
            b.add(new Btn("lock", g.doorLocked ? "ОТКРЫТЬ" : "ЗАПЕРЕТЬ", 270, 446, 154, 64)
                .style(g.doorLocked ? 3 : 4).disabled(g.comp < 0 || (!g.meta.verbs[1] && !"belt".equals(g.tool))));
            b.add(new Btn("barricade", g.barricaded ? "СТОИТ" : "БАРРИК.", 436, 446, 154, 64)
                .style(g.barricaded ? 3 : 4).disabled(g.comp < 0 || !g.meta.verbs[4] || (!g.barricaded && g.food <= 0 && g.weaponDur <= 0)));
            b.add(new Btn("journal", "ЖУРНАЛ И УРОКИ", 104, 526, 486, 66));

            // Правая колонка: Игра и настройки (x=632, w=544).
            b.add(new Btn("resume", "ПРОДОЛЖИТЬ", 632, 154, 544, 68).style(1));
            b.add(new Btn("mute", g.meta.muted ? "ЗВУК: ВЫКЛ" : "ЗВУК: ВКЛ", 632, 232, 544, 62)
                .style(g.meta.muted ? 2 : 3));
            b.add(new Btn("vibrate", g.meta.vibrate ? "ВИБРАЦИЯ: ВКЛ" : "ВИБРАЦИЯ: ВЫКЛ", 632, 304, 544, 62)
                .style(g.meta.vibrate ? 3 : 2));
            b.add(new Btn("help", "КАК ИГРАТЬ", 632, 376, 544, 62));
            b.add(new Btn("audit", "САМОПРОВЕРКА (АУДИТ)", 632, 448, 544, 62).style(3));
            b.add(new Btn("menu", "ВЫЙТИ В МЕНЮ", 632, 526, 544, 66).style(2));
        } else if (g.state == Game.NOTE) {
            b.add(new Btn("close_note", "СВЕРНУТЬ", 470, 608, 340, 78).style(1));
        } else if (g.state == Game.PLAY) {
            // СТРОГО 3 КНОПКИ В ИГРЕ (никогда не больше!):
            // 1) ПАУЗА (верхний правый угол — открывает рюкзак, навыки, настройки и аудит).
            b.add(new Btn("pause", "ПАУЗА", 1076, 12, 190, 62)
                .style(g.bleeding || g.hp < 35f ? 2 : 4));
            // 2) Вспомогательная фиксированная кнопка (СВЕТ / БАТАР. / УКЛОН. / БЛОК / ДЫХАНИЕ).
            b.add(new Btn("sec", g.secButtonLabel(), 652, 584, 256, 116)
                .style(g.secButtonStyle()).disabled(g.secButtonDisabled()));
            // 3) Огромная главная контекстная кнопка под большой палец.
            b.add(new Btn("action", g.mainActionLabel(), 924, 576, 342, 124)
                .style(g.mainActionStyle()).disabled(!g.mainActionAvailable()));
        }
        return b;
    }

    // ---------- Примитивы ----------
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
    static float sx(float x) { return x / 1000f * W; }

    static int fitFont(String s, float maxW, int maxSz, int minSz) {
        if (s == null || s.isEmpty()) return maxSz;
        int len = safeText(s).length();
        int est = (int) (maxW / Math.max(1f, len * 0.72f));
        return Math.max(minSz, Math.min(maxSz, est));
    }

    static void glow(List<DrawCmd> o, float x, float y, float rad, int rgb, int alpha) {
        if (alpha <= 1) return;
        int steps = 8;
        int maxStepA = Math.max(2, alpha / 3);
        for (int i = steps; i >= 1; i--) {
            float t = i / (float) steps;
            int a = Math.max(1, (int) (maxStepA * (1.0f - t * 0.72f)));
            o.add(DrawCmd.circle(x, y, rad * t, (a << 24) | (rgb & 0xFFFFFF)));
        }
    }

    static void vignette(List<DrawCmd> o, int strength) {
        vignetteTint(o, strength, 0x000000);
    }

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

    // ---------- Скелетные риги (с перекрытием суставов без зазоров) ----------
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
        if (alpha > 30) {
            o.add(DrawCmd.ellipse(cx, floorY - 2, w * 0.44f, 11f, ((alpha * 165 / 255) << 24)));
        }
    }

    // 5 уникальных биомеханических стилей монстров (не перекраска!).
    // Возвращает {yOffPx, torsoRot, headRot, legFRot, legBRot, lungeXPx, scaleX, scaleY, alpha, extraTilt}
    static float[] enemyPose(int scenario, int animState, float time, float walkPhase, float stateT) {
        float yOff = 0f, torsoRot = 0f, headRot = 0f, legF = 0f, legB = 0f;
        float lungeX = 0f, scaleX = 1f, scaleY = 1f, alpha = 255f, extraTilt = 0f;
        float cyc = walkPhase * (float) (Math.PI * 2.0);
        float s = (float) Math.sin(cyc);
        float cs = (float) Math.cos(cyc);

        // Индивидуальный характер походки и покоя каждого монстра.
        if (animState == Game.E_WALK || animState == Game.E_SEARCH) {
            float spdMul = animState == Game.E_SEARCH ? 0.65f : 1.0f;
            switch (scenario) {
                case 0: // Солдат: жёсткий чеканный марш
                    legF = 18f * s * spdMul;
                    legB = -18f * s * spdMul;
                    torsoRot = 5f + 3f * Math.abs(s);
                    headRot = -2f * s;
                    yOff = -Math.abs(s) * 5f;
                    break;
                case 1: // Жена: жуткое плавное скольжение, опущенная голова
                    legF = 8f * s * spdMul;
                    legB = -6f * cs * spdMul;
                    torsoRot = 4f + 5f * (float) Math.sin(time * 2.2f);
                    headRot = 14f + 7f * (float) Math.sin(time * 1.9f);
                    yOff = -4f - 5f * (float) Math.sin(time * 2.4f);
                    extraTilt = 3f * (float) Math.sin(time * 1.7f);
                    break;
                case 2: // Дочь: кукольные прыжки, резкий наклон головы
                    legF = 24f * s * spdMul;
                    legB = -24f * s * spdMul;
                    yOff = -Math.abs(s) * 18f;
                    torsoRot = 8f * cs;
                    headRot = (Math.sin(time * 3.1f) > 0.35 ? 26f : -22f);
                    break;
                case 3: // Пассажир: тяжёлая асимметричная хромота
                    legF = 19f * s * spdMul;
                    legB = -7f * Math.max(0f, -s) * spdMul;
                    torsoRot = 12f + 7f * Math.max(0f, s);
                    headRot = -6f + 5f * s;
                    yOff = Math.max(0f, s) * 8f - 4f;
                    break;
                default: // Двойник: жутко спокойная ровная поступь
                    legF = 14f * s * spdMul;
                    legB = -14f * s * spdMul;
                    torsoRot = 2f * s;
                    headRot = -3f * (float) Math.sin(time * 1.3f);
                    yOff = -Math.abs(s) * 2.5f;
                    break;
            }
        } else if (animState == Game.E_IDLE) {
            float br = (float) Math.sin(time * (scenario == 2 ? 3.2f : 1.9f));
            scaleY = 1f + 0.022f * br;
            torsoRot = scenario == 3 ? 8f + 2f * br : (scenario == 1 ? 3f * br : 1.5f * br);
            headRot = scenario == 2 ? 20f * (br > 0.3f ? 1f : -0.6f) : (scenario == 1 ? 14f + 4f * br : -3f * br);
        } else if (animState == Game.E_ALERT) {
            float p = 1f - Math.max(0f, Math.min(1f, stateT / 0.35f));
            float j = (float) Math.sin(p * Math.PI);
            yOff = -12f * j;
            torsoRot = -8f * j;
            headRot = (scenario == 2 ? 28f : 14f) * j;
            scaleX = 1f - 0.04f * j;
            scaleY = 1f + 0.06f * j;
        } else if (animState == Game.E_WINDUP) {
            // Замах читается мгновенно: сильный оттяг назад + приподнятая голова.
            float p = 1f - Math.max(0f, Math.min(1f, stateT / 0.85f));
            float trem = (float) Math.sin(time * 36f) * 2.5f;
            torsoRot = -22f * p + trem;
            headRot = -12f * p;
            legF = -10f * p;
            legB = 12f * p;
            lungeX = -18f * p;
            yOff = 6f * p;
            scaleX = 1f + 0.05f * p;
            scaleY = 1f - 0.06f * p;
        } else if (animState == Game.E_STRIKE) {
            float p = 1f - Math.max(0f, Math.min(1f, stateT / 0.28f));
            float snap = (float) Math.sin(Math.min(1f, p * 1.4f) * Math.PI * 0.5f);
            torsoRot = 26f * snap;
            headRot = 10f * snap;
            legF = 18f * snap;
            legB = -20f * snap;
            lungeX = (scenario == 0 ? 44f : (scenario == 4 ? 38f : 32f)) * snap;
            scaleX = 1f + 0.08f * (1f - p);
            scaleY = 1f - 0.05f * (1f - p);
        } else if (animState == Game.E_MISS) {
            float p = Math.max(0f, Math.min(1f, stateT / 0.42f));
            torsoRot = 18f * p;
            headRot = 12f * p;
            lungeX = 14f * p;
            yOff = 6f * p;
        } else if (animState == Game.E_STAGGER) {
            float p = Math.max(0f, Math.min(1f, stateT / 0.42f));
            torsoRot = -28f * p;
            headRot = -18f * p;
            legF = -14f * p;
            lungeX = -20f * p;
            scaleX = 1f - 0.06f * p;
            scaleY = 1f + 0.06f * p;
        } else if (animState == Game.E_APPEAR) {
            // Плавное проявление из тьмы по мере уменьшения stateT: 0.65 -> 0.
            float p = Math.max(0f, Math.min(1f, (0.65f - stateT) / 0.65f));
            alpha = 24f + 231f * p;
            yOff = 18f * (1f - p);
            torsoRot = -10f * (1f - p);
            scaleY = 0.86f + 0.14f * p;
        } else if (animState == Game.E_DEATH) {
            // Плавное оседание на пол с подгибанием ног: stateT 0.85 -> 0.
            float p = 1f - Math.max(0f, Math.min(1f, stateT / 0.85f));
            torsoRot = -56f * Math.min(1f, p * 1.25f);
            headRot = -22f * p;
            legF = 28f * p;
            legB = -18f * p;
            yOff = 48f * p * p;
            alpha = 255f * (1f - Math.max(0f, (p - 0.42f) / 0.58f));
            scaleY = 1f - 0.24f * p;
        }
        return new float[]{yOff, torsoRot, headRot, legF, legB, lungeX, scaleX, scaleY, alpha, extraTilt};
    }

    // Нейтральные углы покоя для ног монстров (e0..e4): в Y-down координатах "-" двигает ногу вперёд (вправо), "+" назад (влево).
    static final float[][] ENEMY_IDLE_LEGS = {
        {-18f, 16f}, // e0 passenger
        {-9f,   9f}, // e1 daughter
        {-21f, 19f}, // e2 soldier
        {-12f, 11f}, // e3 wife
        {-20f, 18f}, // e4 double
    };

    static void drawEnemyRig(List<DrawCmd> o, int scenario, int animState, float cx, float floorY,
                             float baseH, boolean flip, float time, float walkPhase, float stateT, float alphaMul) {
        float mb = (animState == Game.E_WALK || animState == Game.E_SEARCH || animState == Game.E_WINDUP || animState == Game.E_STRIKE) ? 1f : 0f;
        drawEnemyRig(o, scenario, animState, cx, floorY, baseH, flip, time, walkPhase, stateT, alphaMul, mb);
    }

    static void drawEnemyRig(List<DrawCmd> o, int scenario, int animState, float cx, float floorY,
                             float baseH, boolean flip, float time, float walkPhase, float stateT, float alphaMul, float moveBlend) {
        int si = ENEMY_SPRITE[Math.max(0, Math.min(4, scenario))];
        float[] sp = ENEMY_RIG[si];
        float refW = sp[0], refH = sp[1], neck = sp[2], hip = sp[3], split = sp[4], ov = sp[5], legOv = sp[6];
        float[] pose = enemyPose(scenario, animState, time, walkPhase, stateT);
        float yOff = pose[0], torsoRot = pose[1], headRot = pose[2], legF = pose[3], legB = pose[4];
        float lungeX = pose[5], scaleX = pose[6], scaleY = pose[7], alpha = pose[8] * alphaMul, extraTilt = pose[9];
        int a = Math.max(0, Math.min(255, (int) alpha));
        if (a <= 2) return;

        // Плавное сведение ног в покое (ноль замершего полушага!).
        float mb = Math.max(0f, Math.min(1f, moveBlend));
        boolean inCombatPose = (animState == Game.E_WINDUP || animState == Game.E_STRIKE || animState == Game.E_STAGGER || animState == Game.E_DEATH || animState == Game.E_MISS);
        if (!inCombatPose) {
            float idleB = ENEMY_IDLE_LEGS[si][0];
            float idleF = ENEMY_IDLE_LEGS[si][1];
            legB = idleB * (1f - mb) + legB * mb;
            legF = idleF * (1f - mb) + legF * mb;
            yOff += 3f * (1f - mb);
        }

        float drawH = baseH * scaleY;
        float drawW = baseH * (refW / refH) * scaleX;
        float dirSign = flip ? -1f : 1f;
        float rx = Math.max(drawW * 0.4f + 8f, Math.min(W - drawW * 0.4f - 8f, cx + dirSign * lungeX));
        float topY = floorY - drawH + yOff;
        String pfx = "rig_e" + si + "_";

        drawShadow(o, rx, floorY, drawW, a);
        // 1) Задняя нога
        drawRigPart(o, pfx + "leg_b", 0, hip - ov, split + legOv, refH - (hip - ov),
            refW, refH, rx, topY, drawW, drawH, flip, a, legB, split * 0.55f, hip);
        // 2) Передняя нога
        drawRigPart(o, pfx + "leg_f", split - legOv, hip - ov, refW - (split - legOv), refH - (hip - ov),
            refW, refH, rx, topY, drawW, drawH, flip, a, legF, split + (refW - split) * 0.45f, hip);
        // 3) Торс
        drawRigPart(o, pfx + "torso", 0, neck - ov, refW, (hip + ov) - (neck - ov),
            refW, refH, rx, topY, drawW, drawH, flip, a, torsoRot + extraTilt, refW * 0.5f, hip);
        // 4) Голова (наследует лёгкое смещение наклона торса)
        float torsoRad = (float) Math.toRadians(torsoRot + extraTilt);
        float spineLen = ((hip - neck) / refH) * drawH;
        float hxOff = (float) Math.sin(torsoRad) * spineLen * dirSign;
        float hyOff = (1f - (float) Math.cos(torsoRad)) * spineLen;
        drawRigPart(o, pfx + "head", 0, 0, refW, neck + ov,
            refW, refH, rx + hxOff, topY + hyOff, drawW, drawH, flip, a, torsoRot * 0.6f + headRot, refW * 0.5f, neck);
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
        float legF = 0f, legB = 0f, torsoRot = 0f, headRot = 0f, yOff = 0f, lanternTilt = 0f, keySwing = 0f;
        float br = (float) Math.sin(time * 1.9f);
        float mb = Math.max(0f, Math.min(1f, moveBlend));

        if (mState == Game.M_ENTER || mState == Game.M_STALK || mState == Game.M_LEAVE) {
            legF = 16f * s * mb + 19f * (1f - mb);
            legB = -16f * s * mb + (-21f) * (1f - mb);
            torsoRot = (5f + 2f * s) * mb + 1.4f * br * (1f - mb);
            headRot = -2f * s * mb - 2.0f * br * (1f - mb);
            yOff = -Math.abs(s) * 4f * mb + 4f * (1f - mb);
            lanternTilt = -12f * s * mb + (float) Math.sin(time * 2.4f) * 6f;
            keySwing = 14f * s * mb;
        } else if (mState == Game.M_SEARCH) {
            // Заглядывает под нижнюю полку, светит фонарём.
            float look = (float) Math.sin(time * 2.5f);
            torsoRot = 24f + 4f * look;
            headRot = 14f + 8f * look;
            legB = -16f; legF = 14f;
            yOff = 18f;
            lanternTilt = -28f + 12f * look;
            keySwing = 10f * look;
        } else if (mState == Game.M_WINDUP) {
            float p = 1f - Math.max(0f, Math.min(1f, stateT / 1.15f));
            torsoRot = -18f * p + (float) Math.sin(time * 32f) * 2f;
            headRot = -10f * p;
            legF = -10f * p; legB = 12f * p;
            lanternTilt = -32f * p;
            yOff = -6f * p;
        } else if (mState == Game.M_PUNCH) {
            torsoRot = 28f;
            headRot = 12f;
            legF = 18f; legB = -18f;
            lanternTilt = 26f;
        } else {
            // Меню / пауза / покой: стоит ровно (ноги вместе!), медленно дышит и покачивает фонарь.
            legB = -21f; legF = 19f;
            yOff = 4f + br * 2.5f;
            torsoRot = 1.6f * br;
            headRot = -2.2f * br;
            lanternTilt = (float) Math.sin(time * 2.0f) * 10f;
            keySwing = (float) Math.sin(time * 1.5f + 0.8f) * 5f;
        }

        float drawH = baseH * (1f + 0.015f * br);
        float drawW = baseH * (refW / refH);
        float rx = Math.max(drawW * 0.42f + 4f, Math.min(W - drawW * 0.42f - 4f, cx));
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
        float hxOff = sT * spineLen * dirSign;
        float hyOff = (1f - cT) * spineLen;
        drawRigPart(o, "rig_cond_head", 0, 0, refW, neck + ov,
            refW, refH, rx + hxOff, topY + hyOff, drawW, drawH, flip, alpha, torsoRot * 0.5f + headRot, refW * 0.5f, neck);

        // Фонарь Контролёра точно привязан к кисти (144, 90) при любом наклоне торса!
        float handLocalX = ((144f - refW * 0.5f) / refW) * drawW;
        float handLocalY = ((90f - hip) / refH) * drawH;
        float rotHandX = rx + dirSign * (handLocalX * cT - handLocalY * sT);
        float rotHandY = topY + (hip / refH) * drawH + (handLocalX * sT + handLocalY * cT);
        float lanW = (36f / refW) * drawW, lanH = (60f / refH) * drawH;
        float lanAng = flip ? -(torsoRot * 0.2f + lanternTilt) : (torsoRot * 0.2f + lanternTilt);
        int warmLan = mState == Game.M_WINDUP ? 0xFF5A42 : blendRgb(0xFFBE5A, auraRgb, 0.25f);
        glow(o, rotHandX, rotHandY + lanH * 0.42f, mState == Game.M_WINDUP ? 132 : 96,
            warmLan, mState == Game.M_WINDUP ? 138 : 88);
        // Едва заметные пылинки-шёпоты цвета текущей истории вокруг фонаря Контролёра.
        for (int wi = 0; wi < 4; wi++) {
            float wa = time * 1.4f + wi * 1.57f;
            float wx = rotHandX + (float) Math.cos(wa) * (24f + wi * 6f);
            float wy = rotHandY + lanH * 0.35f + (float) Math.sin(wa * 1.3f) * 20f;
            o.add(DrawCmd.circle(wx, wy, 2.5f, (0x88 << 24) | (auraRgb & 0xFFFFFF)));
        }
        imgRot(o, "rig_cond_lantern", rotHandX - lanW * 0.5f, rotHandY - lanH * 0.08f, lanW, lanH,
            flip, alpha, lanAng, rotHandX, rotHandY);
    }

    static int blendRgb(int a, int b, float t) {
        int ar = (a >> 16) & 255, ag = (a >> 8) & 255, ab = a & 255;
        int br = (b >> 16) & 255, bg = (b >> 8) & 255, bb = b & 255;
        int r = (int) (ar + (br - ar) * t);
        int g = (int) (ag + (bg - ag) * t);
        int bl = (int) (ab + (bb - ab) * t);
        return (r << 16) | (g << 8) | bl;
    }

    // Бегущие за окном телеграфные столбы и далёкий сигнал светофора (ощущение движения поезда!).
    static void passingPoles(Game g, List<DrawCmd> o, float x0, float y0, float w, float h) {
        float speed = 290f;
        for (int i = 0; i < 2; i++) {
            float off = ((w + 180f) - ((g.time * speed + i * (w + 180f) * 0.5f) % (w + 180f)));
            float px = x0 + off - 90f;
            if (px >= x0 + 2 && px <= x0 + w - 4) {
                r(o, px, y0, 4, h, 0x77121822);
                r(o, px - 6, y0 + 24, 16, 3, 0x66121822);
            }
        }
        // Редкий красный огонёк далёкого переезда.
        float sig = (g.time * 0.22f) % 1f;
        if (sig < 0.24f) {
            float sxp = x0 + w * (1f - sig / 0.24f);
            float syp = y0 + h * 0.68f;
            if (sxp > x0 + 8 && sxp < x0 + w - 8) {
                glow(o, sxp, syp, 20, 0xFF4236, 90);
                o.add(DrawCmd.circle(sxp, syp, 3, 0xEEFF8878));
            }
        }
    }

    static void drawHeroRig(List<DrawCmd> o, float cx, float floorY, float baseH, boolean flip,
                            float time, float walkT, boolean moving, float squash, float leanDeg,
                            float headRot, float scarfWave, int alpha, boolean deadPose) {
        drawHeroRig(o, cx, floorY, baseH, flip, time, walkT, moving ? 1f : 0f, squash, leanDeg, headRot, scarfWave, alpha, deadPose, false);
    }

    static void drawHeroRig(List<DrawCmd> o, float cx, float floorY, float baseH, boolean flip,
                            float time, float walkT, float moveBlend, float squash, float leanDeg,
                            float headRot, float scarfWave, int alpha, boolean deadPose, boolean limping) {
        if (alpha <= 2) return;
        float refW = 136f, refH = 211f, neck = 50f, hip = 130f, split = 62f, ov = 6f, legOv = 10f;
        float mb = Math.max(0f, Math.min(1f, moveBlend));
        float s = (float) Math.sin(walkT * Math.PI * 2.0);
        float br = (float) Math.sin(time * 2.2f);
        float weightShift = (1f - mb) * (float) Math.sin(time * 0.85f) * 1.8f;

        // В покое (mb < 0.22) используем rig_hero_idle_legs (ноги ровно вместе, обе подошвы на полу!).
        // При разгоне плавно переходим к шагающим ногам (в Y-down: -18° заднюю вперёд, +18° переднюю назад).
        float legF = limping ? (20f * s * mb) : (21f * s * mb + 18f * (1f - mb));
        float legB = limping ? (-8f * Math.max(0f, -s) * mb) : (-21f * s * mb + (-18f) * (1f - mb));
        float bob = (Math.abs(s) * (limping ? 2.5f : 4.5f) * mb) + (br * 2.0f * (1f - mb));
        float limpDip = (limping && mb > 0.2f) ? Math.max(0f, s) * 7f * mb : 0f;
        float drawH = baseH * squash * (1f + 0.014f * br * (1f - mb));
        float drawW = baseH * (refW / refH) * (1f + (1f - squash) * 0.25f);
        float torsoRot = deadPose ? -42f : leanDeg + ((limping ? 7f : 4f) + 2.5f * s) * mb + (1.4f * br + (float) Math.sin(time * 1.1f) * 0.9f) * (1f - mb);
        float rx = Math.max(drawW * 0.45f + 4f, Math.min(W - drawW * 0.45f - 4f, cx + weightShift));
        float topY = floorY - drawH - bob + limpDip;
        float dirSign = flip ? -1f : 1f;

        float torsoRad = (float) Math.toRadians(torsoRot);
        float spineLen = ((hip - neck) / refH) * drawH;
        float hxOff = (float) Math.sin(torsoRad) * spineLen * dirSign;
        float hyOff = (1f - (float) Math.cos(torsoRad)) * spineLen;

        // Шарф: приклеен к вороту шеи (rx + hxOff, topY + hyOff) — НИКОГДА не отрывается в бою и приседании!
        float effectiveScarf = (-56f + (float) Math.sin(time * 1.6f) * 3.5f) * (1f - mb)
            + (-10f + scarfWave) * mb;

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
    }

    // ---------- Векторные пиктограммы внутри каждой кнопки ----------
    static void drawBtnPictogram(List<DrawCmd> o, String id, String label, float cx, float cy, int col) {
        if (id == null) return;
        if (id.equals("action") || id.equals("door") || id.equals("go")) {
            String L = label == null ? "" : label;
            if (L.contains("БИТЬ")) {
                o.add(DrawCmd.line(cx - 10, cy + 10, cx + 10, cy - 10, col, 4));
                o.add(DrawCmd.line(cx - 10, cy - 10, cx + 10, cy + 10, col, 3));
                o.add(DrawCmd.circle(cx, cy, 4, col));
            } else if (L.contains("ОГОНЬ")) {
                r(o, cx - 11, cy - 6, 22, 7, col);
                r(o, cx - 10, cy, 7, 11, col);
                o.add(DrawCmd.circle(cx + 13, cy - 3, 2.5f, GOLD));
            } else if (L.contains("ВЗЯТЬ")) {
                // Рука / ладонь захвата предмета
                rr(o, cx - 8, cy - 2, 16, 12, 4, col);
                r(o, cx - 7, cy - 11, 3, 10, col);
                r(o, cx - 2, cy - 13, 3, 12, col);
                r(o, cx + 3, cy - 12, 3, 11, col);
                r(o, cx + 8, cy - 8, 3, 9, col);
            } else if (L.contains("СПРЯТАТЬСЯ") || L.contains("ВЫЛЕЗТИ") || L.contains("ОТМЕНА") || L.contains("ВЫЛЕЗАЕШЬ")) {
                r(o, cx - 13, cy + 3, 26, 4, col);
                r(o, cx - 13, cy - 8, 3, 17, col);
                r(o, cx + 10, cy - 8, 3, 17, col);
                o.add(DrawCmd.circle(cx - 4, cy - 2, 3.2f, col));
                o.add(DrawCmd.circle(cx + 4, cy - 2, 3.2f, col));
            } else if (L.contains("ЧАЙ")) {
                rr(o, cx - 9, cy - 5, 16, 13, 4, col);
                rrs(o, cx + 6, cy - 3, 5, 7, 2, col, 2);
                o.add(DrawCmd.line(cx - 4, cy - 8, cx - 2, cy - 13, col, 2));
                o.add(DrawCmd.line(cx + 2, cy - 8, cx + 4, cy - 13, col, 2));
            } else if (L.contains("ОТДОХНУТЬ") || L.contains("ПЕРЕДОХНУТЬ")) {
                o.add(DrawCmd.circle(cx - 5, cy + 2, 5, col));
                o.add(DrawCmd.circle(cx + 4, cy - 3, 6, col));
                r(o, cx - 11, cy + 7, 22, 4, col);
            } else if (L.contains("ЗАПИСКА")) {
                rr(o, cx - 9, cy - 11, 18, 22, 2, col);
                o.add(DrawCmd.line(cx - 5, cy - 5, cx + 5, cy - 5, 0xFF241A12, 2));
                o.add(DrawCmd.line(cx - 5, cy + 1, cx + 5, cy + 1, 0xFF241A12, 2));
                o.add(DrawCmd.line(cx - 5, cy + 6, cx + 2, cy + 6, 0xFF241A12, 2));
            } else if (L.contains("ПОГОВОРИТЬ") || L.contains("ПОМОЧЬ")) {
                rr(o, cx - 12, cy - 9, 24, 15, 5, col);
                o.add(DrawCmd.poly(new float[]{cx - 5, cy + 6, cx + 2, cy + 6, cx - 7, cy + 12}, col));
            } else if (L.contains("ОБЫСКАТЬ") || L.contains("ПРОВЕРИТЬ") || L.contains("ЗАГАДКА") || L.contains("АНОМАЛИЯ")) {
                rrs(o, cx - 9, cy - 10, 14, 14, 7, col, 2);
                o.add(DrawCmd.line(cx + 2, cy + 2, cx + 11, cy + 11, col, 3));
            } else {
                r(o, cx - 9, cy - 12, 18, 24, 0xFF3E2918);
                rrs(o, cx - 9, cy - 12, 18, 24, 2, col, 2);
                o.add(DrawCmd.circle(cx + 4, cy, 2.3f, col));
                o.add(DrawCmd.line(cx + 10, cy, cx + 15, cy, col, 2));
            }
        } else if (id.equals("attackbtn")) {
            o.add(DrawCmd.line(cx - 10, cy + 10, cx + 10, cy - 10, col, 4));
            o.add(DrawCmd.line(cx - 10, cy - 10, cx + 10, cy + 10, col, 3));
            o.add(DrawCmd.circle(cx, cy, 4, col));
        } else if (id.equals("dodgebtn")) {
            o.add(DrawCmd.line(cx - 12, cy - 4, cx + 4, cy - 4, col, 3));
            o.add(DrawCmd.line(cx - 9, cy + 4, cx + 10, cy + 4, col, 3));
            o.add(DrawCmd.poly(new float[]{cx + 13, cy + 4, cx + 5, cy - 2, cx + 5, cy + 10}, col));
        } else if (id.equals("blockbtn")) {
            o.add(DrawCmd.poly(new float[]{cx, cy - 12, cx + 11, cy - 8, cx + 8, cy + 6, cx, cy + 13, cx - 8, cy + 6, cx - 11, cy - 8}, col));
            o.add(DrawCmd.poly(new float[]{cx, cy - 8, cx + 7, cy - 5, cx + 5, cy + 4, cx, cy + 9, cx - 5, cy + 4, cx - 7, cy - 5}, 0xFF1A2230));
        } else if (id.equals("shoot")) {
            r(o, cx - 11, cy - 6, 22, 7, col);
            r(o, cx - 10, cy, 7, 11, col);
            o.add(DrawCmd.circle(cx + 13, cy - 3, 2.5f, GOLD));
        } else if (id.equals("flash") || id.equals("sec")) {
            if (label != null && (label.contains("ДЫХАНИЕ") || label.contains("ТИШЕ"))) {
                o.add(DrawCmd.circle(cx - 5, cy + 2, 5, col));
                o.add(DrawCmd.circle(cx + 5, cy + 2, 5, col));
                o.add(DrawCmd.line(cx, cy - 10, cx, cy - 1, col, 3));
            } else if (label != null && (label.contains("УКЛОН") || label.contains("БЛОК"))) {
                o.add(DrawCmd.line(cx - 12, cy - 4, cx + 4, cy - 4, col, 3));
                o.add(DrawCmd.line(cx - 9, cy + 4, cx + 10, cy + 4, col, 3));
                o.add(DrawCmd.poly(new float[]{cx + 13, cy + 4, cx + 5, cy - 2, cx + 5, cy + 10}, col));
            } else if (label != null && label.contains("БАТАР")) {
                rrs(o, cx - 7, cy - 10, 14, 21, 2, col, 2);
                r(o, cx - 3, cy - 13, 6, 3, col);
                r(o, cx - 4, cy - 3, 8, 11, col);
            } else {
                r(o, cx - 12, cy - 4, 12, 8, col);
                o.add(DrawCmd.poly(new float[]{cx, cy - 4, cx + 12, cy - 10, cx + 12, cy + 10, cx, cy + 4}, GOLD));
            }
        } else if (id.equals("tool")) {
            rrs(o, cx - 10, cy - 10, 20, 20, 4, col, 2);
            o.add(DrawCmd.line(cx - 5, cy + 5, cx + 5, cy - 5, col, 3));
        } else if (id.equals("audit")) {
            rrs(o, cx - 9, cy - 11, 18, 22, 3, col, 2);
            o.add(DrawCmd.line(cx - 5, cy + 1, cx - 1, cy + 5, GREEN, 3));
            o.add(DrawCmd.line(cx - 1, cy + 5, cx + 6, cy - 4, GREEN, 3));
        } else if (id.equals("battery")) {
            rrs(o, cx - 7, cy - 10, 14, 21, 2, col, 2);
            r(o, cx - 3, cy - 13, 6, 3, col);
            r(o, cx - 4, cy - 3, 8, 11, col);
        } else if (id.equals("food")) {
            rr(o, cx - 11, cy - 6, 22, 13, 5, col);
            o.add(DrawCmd.line(cx - 5, cy - 6, cx - 2, cy + 2, 0xFF241A12, 2));
            o.add(DrawCmd.line(cx + 3, cy - 6, cx + 6, cy + 2, 0xFF241A12, 2));
        } else if (id.equals("med")) {
            rr(o, cx - 10, cy - 10, 20, 20, 4, col);
            r(o, cx - 3, cy - 7, 6, 14, 0xFFC83434);
            r(o, cx - 7, cy - 3, 14, 6, 0xFFC83434);
        } else if (id.equals("breath")) {
            o.add(DrawCmd.circle(cx - 5, cy + 2, 5, col));
            o.add(DrawCmd.circle(cx + 5, cy + 2, 5, col));
            o.add(DrawCmd.line(cx, cy - 10, cx, cy - 1, col, 3));
        } else if (id.equals("journal") || id.equals("close_note")) {
            rr(o, cx - 9, cy - 11, 18, 22, 2, col);
            o.add(DrawCmd.line(cx - 5, cy - 5, cx + 5, cy - 5, 0xFF241A12, 2));
            o.add(DrawCmd.line(cx - 5, cy + 1, cx + 5, cy + 1, 0xFF241A12, 2));
            o.add(DrawCmd.line(cx - 5, cy + 6, cx + 2, cy + 6, 0xFF241A12, 2));
        } else if (id.equals("listen")) {
            rrs(o, cx - 8, cy - 9, 12, 18, 6, col, 2);
            o.add(DrawCmd.line(cx + 7, cy - 6, cx + 10, cy, col, 2));
            o.add(DrawCmd.line(cx + 10, cy, cx + 7, cy + 6, col, 2));
        } else if (id.equals("lock")) {
            rrs(o, cx - 5, cy - 11, 10, 10, 5, col, 2);
            rr(o, cx - 8, cy - 2, 16, 13, 3, col);
            o.add(DrawCmd.circle(cx, cy + 4, 2.2f, 0xFF1A2230));
        } else if (id.equals("barricade")) {
            o.add(DrawCmd.line(cx - 11, cy - 7, cx + 11, cy + 7, col, 4));
            o.add(DrawCmd.line(cx - 11, cy + 7, cx + 11, cy - 7, col, 4));
        } else if (id.equals("pause")) {
            r(o, cx - 7, cy - 10, 5, 20, col);
            r(o, cx + 2, cy - 10, 5, 20, col);
        } else if (id.equals("mute")) {
            o.add(DrawCmd.poly(new float[]{cx - 10, cy - 4, cx - 4, cy - 4, cx + 2, cy - 10, cx + 2, cy + 10, cx - 4, cy + 4, cx - 10, cy + 4}, col));
            if (label != null && label.contains("ВЫКЛ")) {
                o.add(DrawCmd.line(cx + 6, cy - 5, cx + 12, cy + 5, col, 2));
                o.add(DrawCmd.line(cx + 12, cy - 5, cx + 6, cy + 5, col, 2));
            } else {
                o.add(DrawCmd.line(cx + 6, cy - 4, cx + 8, cy, col, 2));
                o.add(DrawCmd.line(cx + 8, cy, cx + 6, cy + 4, col, 2));
                o.add(DrawCmd.line(cx + 10, cy - 8, cx + 13, cy, col, 2));
                o.add(DrawCmd.line(cx + 13, cy, cx + 10, cy + 8, col, 2));
            }
        } else if (id.equals("vibrate")) {
            rrs(o, cx - 5, cy - 10, 10, 20, 2, col, 2);
            o.add(DrawCmd.line(cx - 10, cy - 5, cx - 10, cy + 5, col, 2));
            o.add(DrawCmd.line(cx + 10, cy - 5, cx + 10, cy + 5, col, 2));
        } else if (id.equals("start") || id.equals("continue") || id.equals("resume") || id.equals("retry")) {
            o.add(DrawCmd.poly(new float[]{cx - 7, cy - 11, cx + 11, cy, cx - 7, cy + 11}, col));
        } else if (id.equals("help")) {
            tc(o, "?", cx, cy + 9, 26, col);
        } else if (id.equals("back") || id.equals("menu")) {
            o.add(DrawCmd.poly(new float[]{cx - 10, cy, cx + 2, cy - 10, cx + 2, cy + 10}, col));
            r(o, cx + 1, cy - 3, 9, 6, col);
        }
    }

    // ---------- Иконки объектов в игровом мире ----------
    static void icon(Game g, List<DrawCmd> o, String kind, String label, float x, float y) {
        float bob = (float) Math.sin(g.time * 3.0f + x * 0.01f) * 3f;
        float cy = y + bob;
        o.add(DrawCmd.circle(x, cy, 30, 0xEE10151F));
        o.add(DrawCmd.circle(x, cy, 27, 0x33D9A44A));
        rrs(o, x - 30, cy - 30, 60, 60, 30, 0xF5D9A44A, 2);
        drawPictogram(o, kind, x, cy);
        if (label != null && !label.isEmpty()) {
            float lw = Math.max(128f, Math.min(220f, label.length() * 12.5f + 26f));
            float lx = Math.max(lw / 2f + 8f, Math.min(W - lw / 2f - 8f, x));
            rr(o, lx - lw / 2f, cy + 34, lw, 30, 8, 0xF00E131D);
            rrs(o, lx - lw / 2f, cy + 34, lw, 30, 8, 0xCCFFC95C, 1);
            tsc(o, label, lx, cy + 56, 18, GOLD);
        }
    }

    static void drawPictogram(List<DrawCmd> o, String k, float x, float y) {
        int c = TEXT, gold = GOLD;
        if (k.equals("door")) {
            r(o, x - 11, y - 16, 22, 32, 0xFF4A311E);
            rrs(o, x - 11, y - 16, 22, 32, 2, gold, 2);
            o.add(DrawCmd.circle(x + 5, y, 3, gold));
        } else if (k.equals("hide")) {
            r(o, x - 18, y + 7, 36, 5, gold);
            r(o, x - 18, y - 10, 4, 24, AMBER);
            r(o, x + 14, y - 10, 4, 24, AMBER);
            o.add(DrawCmd.circle(x - 6, y, 4.5f, c));
            o.add(DrawCmd.circle(x + 6, y, 4.5f, c));
            o.add(DrawCmd.circle(x - 6, y, 2, 0xFF10151F));
            o.add(DrawCmd.circle(x + 6, y, 2, 0xFF10151F));
        } else if (k.equals("note") || k.equals("riddle")) {
            rr(o, x - 13, y - 16, 26, 32, 3, 0xFFF2EDE4);
            o.add(DrawCmd.line(x - 8, y - 7, x + 8, y - 7, 0xFF3A3024, 2));
            o.add(DrawCmd.line(x - 8, y, x + 8, y, 0xFF3A3024, 2));
            o.add(DrawCmd.line(x - 8, y + 7, x + 4, y + 7, 0xFF3A3024, 2));
            if (k.equals("riddle")) tc(o, "?", x, y + 9, 25, 0xFF8C2424);
        } else if (k.equals("help")) {
            o.add(DrawCmd.circle(x - 6, y - 4, 7, RED));
            o.add(DrawCmd.circle(x + 6, y - 4, 7, RED));
            o.add(DrawCmd.poly(new float[]{x - 14, y - 1, x + 14, y - 1, x, y + 15}, RED));
        } else if (k.equals("med")) {
            rr(o, x - 13, y - 13, 26, 26, 5, 0xFFF2EDE4);
            r(o, x - 4, y - 9, 8, 18, 0xFFC83434);
            r(o, x - 9, y - 4, 18, 8, 0xFFC83434);
        } else if (k.equals("food")) {
            rr(o, x - 14, y - 8, 28, 16, 6, 0xFFD99A4E);
            o.add(DrawCmd.line(x - 6, y - 8, x - 3, y + 2, 0xFF5A3418, 2));
            o.add(DrawCmd.line(x + 4, y - 8, x + 7, y + 2, 0xFF5A3418, 2));
        } else if (k.equals("key")) {
            o.add(DrawCmd.circle(x - 7, y, 7, gold));
            o.add(DrawCmd.circle(x - 7, y, 3.5f, 0xFF10151F));
            o.add(DrawCmd.line(x, y, x + 15, y, gold, 4));
            o.add(DrawCmd.line(x + 9, y, x + 9, y + 7, gold, 3));
            o.add(DrawCmd.line(x + 14, y, x + 14, y + 5, gold, 3));
        } else if (k.equals("battery")) {
            rrs(o, x - 9, y - 12, 18, 25, 3, c, 2);
            r(o, x - 4, y - 15, 8, 3, c);
            r(o, x - 5, y - 4, 10, 14, gold);
        } else if (k.equals("talk")) {
            rr(o, x - 16, y - 12, 32, 20, 6, 0xFFF2EDE4);
            o.add(DrawCmd.poly(new float[]{x - 7, y + 7, x + 2, y + 7, x - 9, y + 16}, 0xFFF2EDE4));
            o.add(DrawCmd.circle(x - 6, y - 2, 2.5f, 0xFF1C1C1C));
            o.add(DrawCmd.circle(x, y - 2, 2.5f, 0xFF1C1C1C));
            o.add(DrawCmd.circle(x + 6, y - 2, 2.5f, 0xFF1C1C1C));
        } else if (k.equals("anomaly")) {
            o.add(DrawCmd.poly(new float[]{x, y - 16, x + 5, y - 5, x + 16, y, x + 5, y + 5, x, y + 16, x - 5, y + 5, x - 16, y, x - 5, y - 5}, gold));
        } else if (k.equals("smoke")) {
            o.add(DrawCmd.circle(x - 7, y + 3, 7, 0x99DFEEF2));
            o.add(DrawCmd.circle(x + 4, y - 4, 9, 0xB3DFEEF2));
            r(o, x - 15, y + 9, 24, 5, 0xFFE8E2D8);
            r(o, x + 9, y + 9, 5, 5, 0xFFFF6E40);
        } else if (k.equals("gun")) {
            r(o, x - 14, y - 7, 28, 8, c);
            r(o, x - 13, y, 9, 13, 0xFF7D6248);
            o.add(DrawCmd.circle(x + 15, y - 4, 3.5f, gold));
        } else if (k.equals("ammo")) {
            for (int i = -1; i <= 1; i++) {
                r(o, x + i * 8 - 3, y - 5, 6, 16, gold);
                o.add(DrawCmd.circle(x + i * 8, y - 6, 3, 0xFFC87D3A));
            }
        } else if (k.equals("weapon")) {
            o.add(DrawCmd.line(x - 13, y + 13, x + 11, y - 11, c, 5));
            r(o, x + 3, y - 15, 13, 8, 0xFF9EA6B0);
        } else if (k.equals("backpack")) {
            rr(o, x - 13, y - 11, 26, 26, 5, 0xFF6B4C32);
            rrs(o, x - 13, y - 11, 26, 26, 5, gold, 2);
            r(o, x - 13, y - 2, 26, 4, gold);
        } else if (k.equals("check")) {
            o.add(DrawCmd.poly(new float[]{x, y - 15, x + 16, y + 13, x - 16, y + 13}, GOLD));
            r(o, x - 2, y - 5, 4, 10, 0xFF141822);
            o.add(DrawCmd.circle(x, y + 9, 2.2f, 0xFF141822));
        } else if (k.equals("bottle")) {
            rr(o, x - 6, y - 5, 12, 19, 3, 0xFF6BA8B8);
            r(o, x - 3, y - 14, 6, 10, 0xFF8CCAD8);
        } else if (k.equals("belt")) {
            rrs(o, x - 14, y - 5, 28, 10, 3, 0xFFB8864B, 3);
            rrs(o, x - 5, y - 7, 10, 14, 2, gold, 2);
        } else if (k.equals("rod")) {
            o.add(DrawCmd.line(x - 14, y + 12, x + 14, y - 12, gold, 5));
        } else if (k.equals("glass")) {
            o.add(DrawCmd.poly(new float[]{x - 10, y + 10, x, y - 14, x + 11, y + 6}, 0xFFC8E8FF));
        } else if (k.equals("tea")) {
            rr(o, x - 10, y - 6, 20, 16, 4, 0xFFFFC95C);
            r(o, x - 7, y - 4, 14, 5, 0xFF8A4418);
            rrs(o, x + 8, y - 3, 6, 9, 3, gold, 2);
        } else {
            rrs(o, x - 12, y - 12, 18, 18, 9, c, 3);
            o.add(DrawCmd.line(x + 3, y + 3, x + 15, y + 15, gold, 4));
        }
    }

    static void lantern(List<DrawCmd> o, float x, float y, float sway, boolean lit, float flicker, boolean dangerWarn) {
        float lx = x + sway;
        o.add(DrawCmd.line(x, y - 28, lx, y - 13, AMBER, 3));
        rr(o, lx - 9, y - 13, 18, 5, 2, 0xFF3A2E22);
        r(o, lx - 11, y - 8, 22, 26, 0xFF241A12);
        if (lit) {
            int ga = (int) (96 * flicker);
            int rgb = dangerWarn ? 0xB8E0FF : 0xFFBE5A;
            glow(o, lx, y + 5, 44, rgb, ga);
            r(o, lx - 6, y - 4, 12, 18, dangerWarn ? 0xFFD9F0FF : 0xFFFFD98A);
            r(o, lx - 3, y - 1, 6, 12, 0xFFFFFFFF);
        } else {
            r(o, lx - 6, y - 4, 12, 18, 0xFF4A4238);
        }
        o.add(DrawCmd.line(lx - 11, y - 8, lx - 11, y + 18, AMBER, 2));
        o.add(DrawCmd.line(lx + 11, y - 8, lx + 11, y + 18, AMBER, 2));
        rr(o, lx - 9, y + 18, 18, 5, 2, 0xFF3A2E22);
    }

    static float flashlightFlicker(Game g) {
        boolean lit = g.flashlight && g.battery > 0;
        if (!lit) return 0f;
        float warn = g.monsterWarningLevel();
        if (warn > 0f) {
            // Резкое нервное электрическое мерцание от приближения Контролёра!
            float wave = (float) (Math.sin(g.time * 31f) * Math.sin(g.time * 47f));
            return wave > (0.50f - warn * 0.42f) ? (0.14f + 0.25f * (1f - warn)) : 1.0f;
        }
        if (g.battery < 25f) {
            // Медленное усталое угасание севшей батарейки.
            return 0.45f + 0.55f * (0.5f + 0.5f * (float) Math.sin(g.time * 4.8f));
        }
        return 1.0f;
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
            case Game.PAUSE: play(g, o); pauseModal(g, o); break;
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
                int ta = (int) (255 * Math.min(1f, f * 1.4f));
                tser(o, g.transitionLabel, 640, 368, 42, (ta << 24) | (GOLD & 0xFFFFFF), true);
            }
        }

        if (shakeX != 0 || shakeY != 0) {
            for (DrawCmd d : o) {
                d.x += shakeX; d.y += shakeY;
                if (d.type == DrawCmd.LINE) { d.w += shakeX; d.h += shakeY; }
                if (d.type == DrawCmd.IMAGE && Math.abs(d.rot) > 0.01f) { d.pivotX += shakeX; d.pivotY += shakeY; }
                if (d.pts != null) for (int i = 0; i < d.pts.length; i++) d.pts[i] += (i % 2 == 0 ? shakeX : shakeY);
            }
        }

        // Отрисовка кнопок поверх сцены: непрозрачный контрастный фон, живой пружинный отклик при нажатии (#3).
        float btnSlideY = (g.screenAnimT > 0 && g.state != Game.PLAY) ? (g.screenAnimT / 0.28f) * 20f : 0f;
        for (Btn b : buttons(g)) {
            if (!b.draw) continue;
            boolean isPressed = b.id != null && b.id.equals(g.pressedId);
            boolean isBounce = !isPressed && b.id != null && b.id.equals(g.bounceId) && g.btnBounceT > 0f;
            float sc = isPressed ? 0.93f : (isBounce ? (1.0f + 0.045f * (float) Math.sin((1f - g.btnBounceT / 0.18f) * Math.PI)) : 1.0f);
            float bw = b.w * sc, bh = b.h * sc;
            float bx0 = b.x + (b.w - bw) * 0.5f;
            float by = b.y + (b.h - bh) * 0.5f + btnSlideY + (isPressed ? 3f : 0f);

            int fill = b.disabled ? BTN_DIS
                : (b.style == 1 ? (isPressed ? BTN_GOLD_HI : BTN_GOLD)
                : (b.style == 2 ? (isPressed ? BTN_ATK_HI : BTN_ATK)
                : (b.style == 3 ? (isPressed ? BTN_ACT_HI : BTN_ACT)
                : (isPressed ? BTN_HI : BTN))));
            int stroke = b.disabled ? 0xAA787266
                : (b.style == 1 ? 0xFFFFC95C
                : (b.style == 2 ? 0xFFFF7A70
                : (b.style == 3 ? 0xFF7CE08A
                : 0xFFE0B05C)));
            int txtCol = b.disabled ? 0xCCB8B0A0 : (b.style == 1 ? 0xFFFFF0C4 : TEXT);
            int icoCol = b.disabled ? 0xAA9A9284 : (b.style == 1 ? GOLD : (b.style == 2 ? RED : (b.style == 3 ? GREEN : AMBER)));
            float rad = b.style == 4 ? 10f : 14f;

            // Тень кнопки для чёткого отделения от фона на расстоянии вытянутой руки.
            rr(o, bx0 - 1, by + (isPressed ? 2f : 5f), bw + 2, bh + 1, rad + 1, 0xA6000000);
            rr(o, bx0, by, bw, bh, rad, fill);
            // Световой блик (ярче при нажатии — мгновенный тактильный отклик).
            if (!b.disabled) {
                rr(o, bx0 + 4, by + 2, bw - 8, isPressed ? bh - 4 : 6, isPressed ? rad - 2 : 3,
                    isPressed ? 0x22FFE8B0 : 0x28FFFFFF);
            }
            rrs(o, bx0, by, bw, bh, rad, stroke, (b.style == 1 || b.style == 2 || b.style == 3 || isPressed) ? 3 : 2);

            boolean showIcon = bw >= 120f && !b.id.startsWith("up") && !b.id.startsWith("verb")
                && !b.id.equals("keepsake") && !b.id.equals("wagon0") && !b.id.startsWith("ev");
            float txtX, maxTxtW;
            if (showIcon) {
                float icx = bx0 + (bw <= 160 ? 22f : 34f);
                drawBtnPictogram(o, b.id, b.label, icx, by + bh / 2f, icoCol);
                float padLeft = (bw <= 160 ? 38f : 58f);
                maxTxtW = bw - padLeft - 10f;
                txtX = bx0 + padLeft + maxTxtW / 2f;
            } else {
                maxTxtW = bw - 20f;
                txtX = bx0 + bw / 2f;
            }
            int maxSz = (bh >= 96 ? 30 : (bh >= 76 ? 26 : (bh >= 60 ? 22 : 19)));
            if (b.style == 4) maxSz = 21;
            int size = fitFont(b.label, maxTxtW, maxSz, 13);
            tsc(o, b.label, txtX, by + bh / 2f + size * 0.35f, size, txtCol);
        }

        // Круги от касаний.
        for (Game.Ripple rp : g.ripples) {
            float p = 1f - rp.t / rp.maxT;
            float rad = 10f + p * 36f;
            int a = (int) (180 * (1f - p));
            rrs(o, rp.x - rad, rp.y - rad, rad * 2, rad * 2, rad, (a << 24) | (rp.color & 0xFFFFFF), 2);
        }
        return o;
    }

    // ---------- Коридор: реальный bg_corridor.png с 4 сдвижными дверями door_leaf.png ----------
    static void corridor(Game g, List<DrawCmd> o, Game.Wagon w) {
        float swayY = (float) Math.sin(g.time * 4.2f) * 1.3f;
        img(o, "bg_corridor", 0, swayY, W, H, false, 255);
        if (w != null) r(o, 0, 80, W, H - 80, (0x14 << 24) | (Content.WAGON_LIGHT[w.light] & 0xFFFFFF));

        // Аномальное мерцание настенных бра.
        if (w != null && (w.anomaly == 0 || w.anomaly == 4 || g.anomalyPulseT > 0)) {
            float ap = (float) Math.sin(g.time * 18f);
            if (ap > 0.35f) r(o, 0, 80, W, H - 80, 0x22000612);
        }

        // 4 одинаковые двери купе строго на Game.DOOR_X = {165, 385, 605, 825} -> screen {211, 493, 774, 1056}.
        for (int i = 0; i < 4; i++) {
            float cx = sx(Game.DOOR_X[i]);
            float dx0 = cx - DOOR_W_CORR / 2f;
            float dy0 = DOOR_TOP_CORR + swayY;
            boolean near = Math.abs(g.px - Game.DOOR_X[i]) < 54f;

            // Степень открытия сдвижной двери (0..1) по 4-фазной сцене двери (#5).
            float openAmt = 0f;
            if (g.doorAnimT > 0 && g.doorAnimKind == 0 && g.doorAnimTarget == i) {
                float dp = 1f - g.doorAnimT / Math.max(0.01f, g.doorAnimDur);
                if (dp < 0.24f) openAmt = 0f;
                else if (dp < 0.62f) openAmt = (dp - 0.24f) / 0.38f;
                else if (dp < 0.86f) openAmt = 1f;
                else openAmt = Math.max(0f, 1f - (dp - 0.86f) / 0.14f);
            } else if (g.doorOpenT > 0 && g.doorOpenIdx == i) {
                openAmt = Math.min(1f, g.doorOpenT / 0.45f);
            } else if (g.anomalyDoorT > 0 && g.anomalyDoorIdx == i) {
                openAmt = 0.58f * (float) Math.sin(Math.min(1f, g.anomalyDoorT / 1.4f) * Math.PI);
            }
            openAmt = Math.max(0f, Math.min(1f, openAmt));

            // Тёплый свет из открывшегося проёма.
            if (openAmt > 0.02f) {
                int la = (int) (145 * openAmt);
                int lcol = (g.anomalyDoorT > 0 && g.anomalyDoorIdx == i) ? 0x9B7BD4 : 0xFFD990;
                r(o, dx0 + 2, dy0 + 2, DOOR_W_CORR - 4, DOOR_H_CORR - 4, (la << 24) | lcol);
                glow(o, cx, dy0 + DOOR_H_CORR * 0.52f, 120, lcol, (int) (90 * openAmt));
            }

            // Полотно двери door_leaf.png уезжает вправо как настоящая купейная дверь-купе!
            float visW = Math.max(12f, DOOR_W_CORR * (1f - openAmt * 0.85f));
            float leafX = dx0 + (DOOR_W_CORR - visW);
            img(o, "door_leaf", leafX, dy0, visW, DOOR_H_CORR, false, 255);

            // Подсветка активной двери, возле которой стоит герой.
            if (near) {
                glow(o, cx, dy0 + DOOR_H_CORR * 0.48f, 118, 0xFFBE5A, 55);
                rrs(o, dx0 - 5, dy0 - 5, DOOR_W_CORR + 10, DOOR_H_CORR + 6, 4, 0xFFFFD95C, 3);
            }

            // Латунная табличка номера купе над рамой двери (y=244..278).
            rr(o, cx - 58, 244 + swayY, 116, 34, 6, near ? 0xFFFFC95C : 0xFFD4A657);
            rrs(o, cx - 58, 244 + swayY, 116, 34, 6, 0xFF3A2512, 2);
            tc(o, "КУПЕ " + (i + 1), cx, 269 + swayY, 20, 0xFF1D130E);

            // Табличка содержимого двери (тонкая плашка прямо под номером).
            if (w != null && w.chalk[i]) {
                rr(o, cx - 52, 208 + swayY, 104, 28, 6, 0xE614281C);
                rrs(o, cx - 52, 208 + swayY, 104, 28, 6, GREEN, 1);
                tc(o, "+ БЫЛ ЗДЕСЬ", cx, 228 + swayY, 14, GREEN);
            }
            boolean enemyInside = false;
            if (w != null) for (Game.Enemy e : w.enemies) if (!e.dead && e.loc == i) enemyInside = true;
            if (enemyInside) {
                rr(o, cx - 68, 282 + swayY, 136, 26, 6, 0xEC5A1616);
                rrs(o, cx - 68, 282 + swayY, 136, 26, 6, RED, 1);
                tc(o, "! ВРАГ ВНУТРИ", cx, 301 + swayY, 14, 0xFFFFD4D0);
            }
        }

        // Таблички межвагонных переходов слева и справа (с тряской при запертой ручке!).
        boolean rightLocked = w != null && w.locked && !w.unlocked;
        float rattle = (g.lockedRattleT > 0 && g.lockedRattleIdx == 4) ? (float) Math.sin(g.time * 85f) * 6f : 0f;
        rr(o, W - 208 + rattle, 168, 196, 48, 8, rightLocked ? 0xF0521616 : 0xF0141C28);
        rrs(o, W - 208 + rattle, 168, 196, 48, 8, rightLocked ? RED : GOLD, 2);
        tsc(o, g.wagon == 1 ? "ЛОКОМОТИВ >" : (rightLocked ? "ЗАКРЫТО >" : "ВАГОН " + (g.wagon - 1) + " >"),
            W - 110 + rattle, 199, 19, rightLocked ? RED : GOLD);

        rr(o, 10, 168, 142, 48, 8, 0xF0141C28);
        rrs(o, 10, 168, 142, 48, 8, 0xCCA8A090, 2);
        tsc(o, g.wagon < Game.WAGONS ? "< ВАГ. " + (g.wagon + 1) : "ТУПИК", 81, 199, 18, TEXT);

        // Служебный переход ровно между купе 2 и 3.
        if (w != null && w.shortcut && g.wagon > 1) {
            float scx = sx(Game.SHORTCUT_X);
            glow(o, scx, 380, 76, 0x9FE4D6, 55);
            icon(g, o, "door", "ПЕРЕХОД", scx, 380);
        }
    }

    // ---------- Купе: 5 уникальных фонов (все 16 COMP_DECOR распределены логично) ----------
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
        r(o, 0, 0, W, H, 0x1A000810);
        // Погода за окном (#14: снег / дождь / тоннель / станция).
        windowWeather(g, o, 520f, 198f + swayY, 240f, 210f);

        Game.Wagon w = g.cur();
        // Аномалия «Окна-зеркала»: едва заметный призрачный силуэт отражается в окне.
        if (w != null && w.anomaly == 2) {
            float reflA = 0.14f + 0.10f * (float) Math.sin(g.time * 2.1f);
            drawEnemyRig(o, g.scenario, Game.E_IDLE, 640f, 404f + swayY, 150f, true, g.time, 0f, 0f, reflA, 0f);
        }
        // Тонкий пар от латунного самовара + интерактивная чашка чая в классическом купе (#15, #22).
        if ("bg_compartment".equals(bg)) {
            boolean teaAvail = w != null && g.comp >= 0 && !w.teaDone[g.comp];
            for (int si = 0; si < (teaAvail ? 5 : 3); si++) {
                float ph = (g.time * 0.52f + si * 0.20f) % 1f;
                float py = 338f + swayY - ph * 64f;
                float px = 556f + (float) Math.sin(g.time * 2.0f + si * 1.7f) * (4f + ph * 8f);
                int a = (int) ((teaAvail ? 68 : 42) * (1f - ph));
                o.add(DrawCmd.circle(px, py, 4f + ph * 9f, (a << 24) | 0xE6EEF2));
            }
            if (teaAvail && !g.hidden && g.hideBlend < 0.05f) {
                icon(g, o, "tea", "ЧАЙ", 436, 338);
            }
        }

        // Выход справа (та же дверь изнутри купе, всегда на виду).
        boolean near = g.px > Game.EXIT_X - 130;
        if (near) {
            glow(o, 1110, 380, 175, 0xFFBE5A, 65);
            rrs(o, 1020, 180, 182, 415, 6, 0xFFFFD95C, 3);
        }
        rr(o, 1018, 174, 200, 50, 8, 0xF21A4F2F);
        rrs(o, 1018, 174, 200, 50, 8, GREEN, 2);
        tsc(o, "ВЫХОД >", 1118, 207, 25, 0xFFFFFFFF);
        rr(o, 1034, 228, 168, 28, 6, 0xE610151F);
        tc(o, "в коридор", 1118, 248, 17, GOLD);

        // Плашка обстановки купе показывается только когда нет тоста/баннера/пряток (никаких стопок панелей!).
        if (w != null && g.comp >= 0 && g.msgT <= 0 && g.bannerT <= 0 && !g.hidden) {
            rr(o, 320, 126, 640, 54, 10, 0xEC0E131D);
            rrs(o, 320, 126, 640, 54, 10, 0xAAC8A05A, 1);
            tsc(o, Content.COMP_DECOR[w.decor[g.comp]], 640, 150, 18, TEXT);
            tc(o, Content.COMP_PASSENGER[w.passenger[g.comp]], 640, 172, 15, DIM);
        }

        if (!g.hidden && g.hideBlend < 0.05f) {
            icon(g, o, "hide", "СПРЯТАТЬСЯ", 150, 444);
            String act = g.compActionLabel();
            if (!act.isEmpty()) {
                String k = act.equals("ОБЫСКАТЬ") ? "search"
                    : act.equals("ПОГОВОРИТЬ") ? "talk"
                    : act.equals("ЗАГАДКА") ? "riddle"
                    : act.equals("ПОМОЧЬ") ? "help"
                    : act.equals("ПРОВЕРИТЬ") ? "check" : "anomaly";
                icon(g, o, k, act, 640, 294);
            } else {
                icon(g, o, "note", "ЗАПИСКА", 640, 344);
            }
        }
    }

    // ---------- Курилка-сейф-зона ----------
    static void smokingRoom(Game g, List<DrawCmd> o) {
        float swayY = (float) Math.sin(g.time * 4.2f) * 1.1f;
        img(o, "bg_smoking", 0, swayY, W, H, false, 255);
        r(o, 0, 0, W, H, 0x14180C06);
        windowWeather(g, o, 496f, 200f + swayY, 290f, 180f);
        glow(o, 640, 165, 220, 0xFFBE5A, 55);

        for (int i = 0; i < 6; i++) {
            float ph = (g.time * 0.45f + i / 6f) % 1f;
            float sy = 482f - ph * 145f;
            float sxp = 830f + (float) Math.sin(g.time * 1.6f + i * 1.3f) * (8f + ph * 18f);
            float rad = 6f + ph * 22f;
            int a = (int) (72 * (1f - ph));
            o.add(DrawCmd.circle(sxp, sy, rad, (a << 24) | 0xD8E4E8));
        }

        rr(o, 32, 174, 196, 52, 8, 0xF2141A24);
        rrs(o, 32, 174, 196, 52, 8, DIM, 2);
        tsc(o, "< ВАГОН " + g.smokeLeftWagon, 130, 208, 21, TEXT);

        rr(o, W - 228, 174, 196, 52, 8, 0xF21A3220);
        rrs(o, W - 228, 174, 196, 52, 8, GOLD, 2);
        tsc(o, "ВАГОН " + g.smokeRightWagon + " >", W - 130, 208, 21, GOLD);

        rr(o, 390, 174, 500, 38, 8, 0xEA0E161A);
        rrs(o, 390, 174, 500, 38, 8, GREEN, 2);
        tsc(o, "СЕЙФ-ЗОНА · ОТДЫХ И СОХРАНЕНИЕ", 640, 200, 18, TEAL);

        icon(g, o, "smoke", g.smokeRested ? "ПЕРЕДОХНУТЬ" : "ОТДЫХ (+ЗД)", 640, 290);
    }

    // Погода за окнами вагонов и курилки (#14).
    static void windowWeather(Game g, List<DrawCmd> o, float x0, float y0, float w, float h) {
        if (g.weather == Game.W_TUNNEL) {
            r(o, x0, y0, w, h, 0xE6040508);
            // Редкий тусклый фонарь стены тоннеля.
            float tx = x0 + ((w + 160f) - ((g.time * 420f) % (w + 160f))) - 80f;
            if (tx > x0 + 6 && tx < x0 + w - 12) glow(o, tx, y0 + h * 0.42f, 24, 0xFF9A52, 55);
            return;
        }
        if (g.weather == Game.W_RAIN) {
            r(o, x0, y0, w, h, 0x3308121E);
            Random rr = new Random(99);
            for (int i = 0; i < 24; i++) {
                float rx = x0 + ((rr.nextFloat() * w + g.time * 110f) % w);
                float ry = y0 + ((rr.nextFloat() * h + g.time * 340f) % h);
                float ex = Math.max(x0, rx - 8f);
                float ey = Math.min(y0 + h, ry + 18f);
                o.add(DrawCmd.line(rx, ry, ex, ey, 0x88B8D4F0, 2));
            }
            passingPoles(g, o, x0, y0, w, h);
            return;
        }
        if (g.weather == Game.W_STATION) {
            r(o, x0, y0, w, h, 0x2220140A);
            for (int i = 0; i < 3; i++) {
                float lx = x0 + ((w + 220f) - ((g.time * 360f + i * 165f) % (w + 220f))) - 110f;
                if (lx > x0 + 4 && lx < x0 + w - 4) {
                    glow(o, lx, y0 + h * 0.35f, 44, 0xFFD990, 95);
                    r(o, lx - 2, y0 + h * 0.35f, 4, h * 0.65f, 0x881A1818);
                }
            }
            r(o, x0, y0 + h * 0.78f, w, h * 0.22f, 0x552E2822);
            return;
        }
        // Снег по умолчанию.
        snow(g, o, 18, x0, y0, w, h, 46f, 118);
        passingPoles(g, o, x0, y0, w, h);
    }

    // ---------- Герой: артикулированный риг, физические прятки, подшаг атаки, дрожь от холода ----------
    static void hero(Game g, List<DrawCmd> o, float hx, float floor) {
        float squash = 1f, leanDeg = g.visualTilt * 7f, headRot = 0f, alpha = 255f;
        float scarfWave = (g.moveBlend > 0.1f ? (float) Math.sin(g.walkT * 18f) * 14f : 0f);
        String badge = null;
        boolean deadPose = false;

        // Редкое оглядывание через плечо в покое (#4).
        if (g.glanceT > 0f && g.moveBlend < 0.2f && !g.hidden) {
            float gp = (float) Math.sin((1f - g.glanceT / 1.0f) * Math.PI);
            headRot += g.glanceDir * 16f * gp;
        }

        // 4-фазная сцена двери (#5: рука к ручке -> дверь -> шаг внутрь -> закрывается).
        float doorScale = 1f, doorShiftX = 0f;
        if (g.doorAnimT > 0f) {
            float dp = 1f - g.doorAnimT / Math.max(0.01f, g.doorAnimDur);
            if (dp < 0.24f) {
                float p = dp / 0.24f;
                leanDeg += 14f * p; headRot += 8f * p;
            } else if (dp < 0.62f) {
                leanDeg += 10f;
            } else if (dp < 0.86f) {
                float p = (dp - 0.62f) / 0.24f;
                doorScale = 1f - 0.14f * p;
                alpha = 255f - 95f * p;
                float targetDoorX = g.doorAnimKind == 0 ? sx(Game.DOOR_X[g.doorAnimTarget])
                    : (g.doorAnimKind == 1 ? sx(Game.EXIT_X + 20f) : hx + g.facing * 26f);
                doorShiftX = (targetDoorX - hx) * p * 0.65f;
                leanDeg += 12f;
            } else {
                doorScale = 0.86f;
                alpha = 115f;
            }
        }

        // Физический наклон при подборе предмета (#5: тянется -> берёт в руку -> выпрямляется).
        float pickupP = g.pickupBlend > 0f ? (1f - g.pickupBlend / 0.48f) : -1f;
        if (pickupP >= 0f) {
            float curve = (float) Math.sin(pickupP * Math.PI);
            squash = Math.min(squash, 1f - 0.26f * curve);
            leanDeg += 24f * curve;
            headRot += 16f * curve;
        }

        if (g.animT > 0) {
            float p = 1f - g.animT / g.animDur, curve = (float) Math.sin(p * Math.PI);
            switch (g.anim) {
                case "eat": headRot -= 10f * curve; badge = "+ЗД"; break;
                case "med": headRot -= 6f * curve; badge = "++"; break;
                case "battery": leanDeg += 8f * curve; headRot += 10f * curve; badge = "БАТ."; break;
                case "note": leanDeg += 10f * curve; headRot += 12f * curve; badge = "..."; break;
                case "block": squash = Math.min(squash, 1f - 0.10f * curve); leanDeg -= 12f * curve; break;
                case "dodge": squash = Math.min(squash, 1f - 0.26f * curve); leanDeg += 28f * curve; break;
                case "hurt": leanDeg -= 24f * curve; headRot -= 18f * curve; break;
                case "death": squash = 1f - 0.45f * p; deadPose = true; break;
                case "no": headRot += (float) Math.sin(p * Math.PI * 4) * 12f; break;
                case "smoke": squash = Math.min(squash, 1f - 0.14f * curve); headRot -= 8f * curve; badge = "тепло"; break;
            }
        }

        // Физический переход залезания под НИЖНЮЮ полку на пол (#5: 0 standing -> 0.34 crouch -> 0.80 crawl under -> 1.0 breathing).
        float hb = g.hidden ? 1f : Math.max(0f, Math.min(1f, g.hideBlend));
        if (hb > 0.01f) {
            float startScrX = sx(g.hideStartX);
            float hcx, hfl, hbh, hsq, hlean, hhead;
            if (hb < 0.34f) {
                float p = hb / 0.34f;
                hcx = startScrX + (252f - startScrX) * p;
                hfl = floor;
                hbh = 286f - 66f * p;
                hsq = 1f - 0.32f * p;
                hlean = 34f * p;
                hhead = 14f * p;
            } else if (hb < 0.80f) {
                float p = (hb - 0.34f) / 0.46f;
                hcx = 252f + (196f - 252f) * p;
                hfl = floor + (630f - floor) * p;
                hbh = 220f + (126f - 220f) * p;
                hsq = 0.68f + 0.10f * p;
                hlean = 34f + 10f * (float) Math.sin(p * Math.PI);
                hhead = 14f;
            } else {
                hcx = 196f; hfl = 630f; hbh = 126f;
                float br = (float) Math.sin(g.time * (g.breathT > 0 ? 1.4f : 3.2f));
                hsq = 0.78f + 0.03f * br;
                hlean = 34f; hhead = 14f;
            }
            glow(o, hcx, hfl - 36, 68, 0xFFE9B0, 26);
            drawHeroRig(o, hcx, hfl, hbh, hb > 0.75f ? (g.facing < 0) : true, g.time, g.walkT,
                hb < 0.32f ? 0.35f : 0f, hsq, hlean, hhead, 0f, 255, false, false);
            if (hb >= 0.45f) {
                // Тень и край рамы нижней полки ПОВЕРХ героя — видно, что он именно ПОД полкой!
                r(o, 58, 526, 250, 22, 0xCC0A0706);
                r(o, 58, 524, 250, 4, 0xAA3A2416);
            }
            if (hb >= 0.80f) {
                rr(o, 196f - 110, 456, 220, 34, 8, 0xF20E131D);
                rrs(o, 196f - 110, 456, 220, 34, 8, g.breathT > 0 ? TEAL : GOLD, 2);
                tsc(o, g.breathT > 0 ? "НЕ ДЫШИШЬ" : "ПОД ПОЛКОЙ", 196f, 480, 18, g.breathT > 0 ? TEAL : GOLD);
                if (g.breathT > 0) {
                    rr(o, 196f - 92, 496, 184, 10, 4, 0xEE181C26);
                    rr(o, 196f - 92, 496, 184 * Math.min(1f, g.breathT / 2.4f), 10, 4, TEAL);
                }
            }
            return;
        }

        // След уклонения.
        if (g.dodgeT > 0.12f) {
            int ga = (int) (110 * (g.dodgeT / 0.48f));
            drawHeroRig(o, sx(g.dodgeGhostX), floor, 286f, g.dodgeDir < 0, g.time, g.walkT, 1f, 0.92f, 22f, 0f, -18f, ga, false, false);
        }

        // Плавный подшаг -> удар -> возврат (Game.attackOffsetX, без телепорта!).
        float lunge = sx(g.attackOffsetX) - sx(0);
        if (g.attackT > 0) {
            float p = 1f - g.attackT / 0.42f;
            leanDeg += (p < 0.35f ? -12f : 26f * (float) Math.sin(Math.min(1f, (p - 0.3f) / 0.7f) * Math.PI));
        }

        float drawX = Math.max(58f, Math.min(W - 58f, hx + lunge + doorShiftX));
        boolean lit = g.flashlight && g.battery > 0;
        float flick = flashlightFlicker(g);
        boolean warn = g.monsterWarningLevel() > 0f;
        glow(o, drawX, floor - 148, 120, warn ? 0x9CD4FF : 0xFFE9B0, (int) (lit ? 42 * flick : 16));
        drawHeroRig(o, drawX, floor, 286f * doorScale, g.facing < 0, g.time, g.walkT, g.moveBlend, squash, leanDeg, headRot, scarfWave, (int) alpha, deadPose, g.limp);

        // Предмет в руке при подборе (#5).
        if (pickupP >= 0.25f && pickupP <= 0.78f && !g.pickupKind.isEmpty()) {
            float lift = (pickupP - 0.25f) / 0.53f;
            drawPictogram(o, g.pickupKind.equals("memory") ? "anomaly" : g.pickupKind,
                drawX + g.facing * 42f, floor - 102f - lift * 62f);
        }

        // Фонарь в руке с дрожью от холода (#15) и двойным мерцанием (батарея vs Контролёр).
        float coldShiver = g.cold > 45f ? (float) Math.sin(g.time * 34f) * (3.2f * (g.cold - 45f) / 55f) : 0f;
        float sway = (g.moveBlend > 0.1f ? (float) Math.sin(g.walkT * Math.PI * 2) * 8f * g.moveBlend : (float) Math.sin(g.time * 2f) * 2f) + coldShiver;
        lantern(o, drawX + g.facing * 50f * doorScale, floor - 140f * doorScale, sway, lit, flick, warn && lit);

        // Дуга удара вынесена вперёд, чтобы не перекрывать лицо героя.
        if (g.attackT > 0) {
            float p = 1f - g.attackT / 0.42f;
            if (p > 0.28f && p < 0.85f) {
                float cx0 = drawX + g.facing * 68f, cy0 = floor - 144f;
                int segs = 7;
                for (int i = 0; i < segs; i++) {
                    double a0 = -1.15 + i * 2.15 / segs;
                    double a1 = -1.15 + (i + 1) * 2.15 / segs;
                    o.add(DrawCmd.line(
                        cx0 + g.facing * (float) (Math.cos(a0) * 92), cy0 + (float) (Math.sin(a0) * 86),
                        cx0 + g.facing * (float) (Math.cos(a1) * 92), cy0 + (float) (Math.sin(a1) * 86),
                        0xCCFFD94D, 10 - i / 2));
                    o.add(DrawCmd.line(
                        cx0 + g.facing * (float) (Math.cos(a0) * 92), cy0 + (float) (Math.sin(a0) * 86),
                        cx0 + g.facing * (float) (Math.cos(a1) * 92), cy0 + (float) (Math.sin(a1) * 86),
                        0xFFFFF6DE, 4));
                }
            }
        }
        // Выстрел.
        if (g.muzzleT > 0) {
            float mx = sx(g.muzzleX), hxEnd = sx(g.muzzleHitX), my = floor - 158f;
            o.add(DrawCmd.line(mx, my, hxEnd, my, 0xEEFFF2C0, 4));
            glow(o, mx, my, 58, 0xFFD94D, 160);
        }
        // Щит блока.
        if (g.blockT > 0) {
            float bx = drawX + g.facing * 66f;
            rr(o, bx - 6, floor - 248, 12, 186, 6, 0xCC9FE4D6);
            o.add(DrawCmd.line(bx, floor - 254, bx, floor - 56, 0xFFF2EDE4, 4));
            tsc(o, "БЛОК", bx, floor - 266, 19, TEAL);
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

        // Находки.
        if (w != null && !g.smoking) {
            for (Game.Loot l : w.loot) {
                if (l.taken || l.comp != g.comp) continue;
                float x = sx(l.x);
                float bob = (float) Math.sin(g.time * 3.8f + l.x) * 4f;
                glow(o, x, 500 + bob, 48, 0xFFC878, 70);
                String k = l.kind.equals("memory") ? "anomaly" : l.kind;
                icon(g, o, k, g.lootName(l.kind), x, 466 + bob);
            }
        }

        // Глубина ночи (#20 — напряжение без таймера) и темнота.
        if (!g.smoking) {
            float nd = g.nightDepth();
            if (nd > 0.08f) r(o, 0, 80, W, H - 80, (((int) (nd * 46)) << 24) | 0x040B1A);
            if (!(g.flashlight && g.battery > 0)) {
                int darkA = g.weather == Game.W_TUNNEL ? 0xB8 : ((w != null && w.anomaly == 3) ? 0xAC : 0x96);
                r(o, 0, 80, W, H - 80, (darkA << 24) | 0x00000A);
                if (comp && g.weather != Game.W_TUNNEL) glow(o, 640, 295, 210, 0x7BA4D8, 42); // лунный свет из окна
                float hxRim = sx(g.displayPx);
                glow(o, hxRim, floor - 140, 96, 0xA8C8E8, 32); // мягкий контурный свет вокруг героя
            } else if (w != null && w.anomaly == 3) {
                r(o, 0, 80, W, H - 80, 0x4800000C);
            } else if (w != null && w.anomaly == 5) {
                r(o, 0, 80, W, H - 80, 0x22181028);
            }
            // #19 Свет фонаря Контролёра пробивается из-за угла/двери ДО его появления!
            boolean lanternSpill = (g.mState == Game.M_WARNING && g.mStateT < 3.6f)
                || (g.mWagon == g.wagon && g.mState >= Game.M_ENTER && g.mLoc != g.comp && g.mState != Game.M_LEAVE);
            if (lanternSpill) {
                float spillX = comp ? 1140f : (g.px > 500 ? 70f : W - 70f);
                float spillDir = comp ? -1f : (g.px > 500 ? 1f : -1f);
                float pSp = 0.65f + 0.35f * (float) Math.sin(g.time * 6.5f);
                glow(o, spillX, floor - 140f, 210f, 0x9CD4FF, (int) (85 * pSp));
                for (int si = 1; si <= 4; si++) {
                    o.add(DrawCmd.ellipse(spillX + spillDir * si * 62f, floor - 115f, si * 58f, si * 34f,
                        (((int) (26 * pSp)) << 24) | 0xFFCC78));
                }
            }
        }

        // #22 Тихий момент: мягкий тёплый отсвет покоя.
        if (g.quietMomentT > 0f) {
            glow(o, 640, 320, 420, 0xFFCC78, (int) (22 * Math.min(1f, g.quietMomentT / 2f)));
        }

        // Враги сценария — артикулированные риги, ТОЛЬКО HP-бар над головой (БЕЗ плавающих кнопок!).
        if (w != null && !g.smoking) {
            for (Game.Enemy e : w.enemies) {
                if (e.loc != g.comp) continue;
                if (e.dead && e.deathT <= 0) continue;
                float x = sx(e.x);
                float baseH = g.scenario == 2 ? 236f : 288f;
                int aState = e.dead ? Game.E_DEATH : e.animState;
                float sT = e.dead ? e.deathT : e.stateT;

                if (!e.dead && e.flashT > 0) {
                    o.add(DrawCmd.circle(x, floor - baseH * 0.5f, 92, 0x55FF4030));
                    o.add(DrawCmd.circle(x, floor - baseH * 0.5f, 52, 0x77FFD94D));
                }
                if (!e.dead && e.animState == Game.E_WINDUP) {
                    float wp = Math.max(0.2f, Math.min(1f, e.windup / 0.68f));
                    o.add(DrawCmd.circle(x, floor - baseH * 0.5f, 98 + 20 * wp, 0x55FF4030));
                    rrs(o, x - 64, floor - baseH - 18, 128, baseH + 16, 12, RED, 3);
                }
                drawEnemyRig(o, g.scenario, aState, x, floor, baseH, e.facing < 0, g.time, e.walkPhase, sT, 1f, e.moveBlend);

                if (!e.dead) {
                    rr(o, x - 60, floor - baseH - 28, 120, 14, 6, 0xF01C1820);
                    rr(o, x - 58, floor - baseH - 26, 116 * Math.max(0, e.hp / e.maxHp), 10, 5, 0xFFE84848);
                    rrs(o, x - 60, floor - baseH - 28, 120, 14, 6, 0xAAFFE2D8, 1);
                    tsc(o, "" + (int) Math.ceil(Math.max(0, e.hp)), x, floor - baseH - 36, 19, TEXT);
                    if (e.animState == Game.E_WINDUP) {
                        rr(o, x - 54, floor - baseH - 74, 108, 28, 7, 0xF25A1414);
                        rrs(o, x - 54, floor - baseH - 74, 108, 28, 7, RED, 2);
                        tsc(o, "ЗАМАХ!", x, floor - baseH - 53, 20, 0xFFFFE6E0);
                    } else if (e.animState == Game.E_ALERT) {
                        tsc(o, "!", x, floor - baseH - 62, 34, GOLD);
                    }
                }
            }
        }

        // Контролёр — главный маскот/событие (никогда не ходит спиной вперёд: flip строго по mFacing!).
        if (!g.smoking && g.mWagon == g.wagon && g.mLoc == g.comp && g.mState >= Game.M_ENTER) {
            float x = sx(g.mX);
            float h = 362f;
            boolean flip = g.mFacing < 0;
            glow(o, x, floor - h * 0.5f, 165, 0x0A162E, 100);
            drawConductorRig(o, x, floor, h, flip, g.time, g.mWalkPhase, g.mState, g.mStateT, 255, g.sc().accent, g.mMoveBlend);
            String mLbl = g.mState == Game.M_LEAVE ? "ОН УХОДИТ..."
                : (g.mState == Game.M_WINDUP ? "ЗАМАХ! УКЛОНЯЙСЯ!"
                : (g.mState == Game.M_SEARCH ? "ОН ИЩЕТ ПОД ПОЛКОЙ..."
                : "ОН · билет не пробит"));
            float tx = Math.max(300f, Math.min(W - 410f, x));
            rr(o, tx - 140, 174, 280, 32, 7, 0xF22D0D0D);
            rrs(o, tx - 140, 174, 280, 32, 7, RED, 2);
            tsc(o, mLbl, tx, 197, 18, 0xFFFFD8D0);
        }

        // Герой поверх мира.
        float hx = sx(g.displayPx);
        hero(g, o, hx, floor);

        // Конус фонаря с дрожью от холода, пылью и глазами в темноте (#19).
        if (g.flashlight && g.battery > 0 && !g.hidden && g.hideDir == 0 && !g.smoking) {
            float flick = flashlightFlicker(g);
            boolean warn = g.monsterWarningLevel() > 0f;
            int coneRgb = warn ? 0xB8DCFF : 0xFFDC96;
            float shiverY = g.cold > 45f ? (float) Math.sin(g.time * 32f) * 3.5f : 0f;
            float fx = hx + g.facing * 50f, fy = floor - 140f + shiverY;
            for (int i = 5; i >= 1; i--) {
                int a = (int) ((26 - i * 3) * flick);
                o.add(DrawCmd.ellipse(fx + g.facing * i * 50f, fy + 4, i * 74f, i * 44f, (a << 24) | coneRgb));
            }
            glow(o, fx, fy, 70, warn ? 0xA8D8FF : 0xFFE9B0, (int) (75 * flick));
            for (int di = 0; di < 9; di++) {
                float dist = 34f + ((g.time * 18f + di * 37f) % 240f);
                float spread = (float) Math.sin(g.time * 1.9f + di * 2.1f) * (10f + dist * 0.14f);
                int da = (int) ((150 * flick) * (1f - dist / 280f));
                if (da > 10) r(o, fx + g.facing * dist, fy + spread, 2.5f, 2.5f, (da << 24) | coneRgb);
            }
        }
        // Глаза в темноте при высокой тревоге / выключенном свете (#6, #19).
        if (!g.smoking && (!g.flashlight || g.fearLightSec >= 100f) && g.sanity < 65f) {
            float blink = (float) Math.sin(g.time * 1.7f) > -0.75f ? 1f : 0f;
            if (blink > 0f) {
                float ex = (g.facing > 0 ? W - 92f : 92f);
                o.add(DrawCmd.circle(ex - 7f, 326f, 2.8f, 0xCCFFDC88));
                o.add(DrawCmd.circle(ex + 7f, 326f, 2.8f, 0xCCFFDC88));
            }
        }

        // Направленные звуковые волны (#9 — полная играбельность без наушников!).
        if (g.soundCueT > 0f) {
            float sa = Math.min(1f, g.soundCueT / 0.8f);
            int scA = ((int) (225 * sa) << 24) | (g.soundCueColor & 0xFFFFFF);
            float cxW = g.soundCueDir < 0 ? 48f : (g.soundCueDir > 0 ? W - 48f : 640f);
            float cyW = g.soundCueDir == 0 ? 204f : 368f;
            for (int ri = 1; ri <= 3; ri++) {
                float pulse = ((g.time * 2.4f + ri * 0.33f) % 1f);
                float rad = 18f + pulse * 44f;
                int ra = ((int) (180 * sa * (1f - pulse)) << 24) | (g.soundCueColor & 0xFFFFFF);
                rrs(o, cxW - rad, cyW - rad, rad * 2, rad * 2, rad, ra, 3);
            }
            if (!g.soundCueLabel.isEmpty()) {
                float lx = g.soundCueDir < 0 ? 156f : (g.soundCueDir > 0 ? W - 156f : 640f);
                rr(o, lx - 120, cyW - 18, 240, 34, 8, ((int) (220 * sa) << 24) | 0x0E131D);
                rrs(o, lx - 120, cyW - 18, 240, 34, 8, scA, 2);
                tsc(o, g.soundCueLabel, lx, cyW + 6, 16, scA);
            }
        }

        // Галлюцинации при низком рассудке.
        if (g.sanity < 30 && !g.smoking) {
            drawEnemyRig(o, g.scenario, Game.E_IDLE, 110, floor, 278, false, g.time, 0f, 0f, 0.28f);
            drawEnemyRig(o, g.scenario, Game.E_IDLE, W - 110, floor, 278, true, g.time, 0f, 0f, 0.28f);
        }

        // Ледяная тревожная виньетка при предупреждении о Контролёре!
        float warnLvl = g.monsterWarningLevel();
        if (warnLvl > 0f && !g.smoking) {
            int pulse = (int) ((35 + 48 * warnLvl) * (0.65f + 0.35f * (float) Math.sin(g.time * 7.5f)));
            vignetteTint(o, pulse, 0x0E2A48);
        }

        dust(g, o);
        vignette(o, g.smoking ? 58 : 82);
        if (g.hurtT > 0) r(o, 0, 0, W, H, ((int) (78 * Math.min(1f, g.hurtT / 0.45f)) << 24) | 0xAA1111);

        // Частицы.
        for (Game.Particle pt : g.particles) {
            int a = (int) (255 * Math.min(1f, pt.t / Math.max(0.1f, pt.maxT)));
            o.add(DrawCmd.circle(sx(pt.x), pt.y, pt.size, (a << 24) | (pt.color & 0xFFFFFF)));
        }

        // Перелёт иконок подобранных предметов в HUD.
        for (Game.FlyingIcon fi : g.flyingIcons) {
            float p = Math.min(1f, fi.t / Math.max(0.05f, fi.dur));
            float ep = 1f - (1f - p) * (1f - p);
            float fx = fi.sx + (fi.ex - fi.sx) * ep;
            float fy = fi.sy + (fi.ey - fi.sy) * ep - (float) Math.sin(p * Math.PI) * 95f;
            o.add(DrawCmd.circle(fx, fy, 24, 0xE610151F));
            rrs(o, fx - 24, fy - 24, 48, 48, 24, GOLD, 2);
            drawPictogram(o, fi.kind.equals("memory") ? "anomaly" : fi.kind, fx, fy);
        }

        // Всплывающие числа урона/находок.
        for (Game.FloatText f : g.floats) {
            int a = (int) (255 * Math.min(1f, f.t / 0.5f));
            tsc(o, f.text, sx(f.x), f.y, 32, (a << 24) | (f.color & 0xFFFFFF));
        }
        hud(g, o);
    }

    public static String objective(Game g) {
        if (g.state != Game.PLAY && g.state != Game.EVENT) return "";
        if (g.hidden) {
            if (g.mWagon == g.wagon && g.mLoc == g.comp && g.mState >= Game.M_ENTER && g.mState != Game.M_LEAVE)
                return "ОН ИЩЕТ ПОД ПОЛКОЙ! Жми ДЫХАНИЕ и держи свет выключенным!";
            return "Под полкой. Слева: ДЫХАНИЕ. Справа: ВЫЛЕЗТИ. В ПАУЗА — рюкзак.";
        }
        if (g.mState == Game.M_WARNING && !g.smoking) return "ФОНАРЬ МИГАЕТ! ОН БЛИЗКО — в купе под полку, выключи свет (кнопка слева)!";
        if (g.mWagon == g.wagon && g.mLoc == g.comp && g.mState >= Game.M_ENTER && g.mState != Game.M_LEAVE)
            return "ОН ЗДЕСЬ! Справа: УКЛОН. и главная кнопка. Или прячься под полку!";
        if (g.smoking) return "Курилка · тепло и сейф-зона. Вперёд (вагон " + g.smokeRightWagon + ") — вправо.";
        if (g.hideDir > 0) return "Залезаешь под полку… Нажми ОТМЕНА, если передумал.";
        if (g.enemyHere()) return "Бой! Справа: УКЛОН./БЛОК и БИТЬ/ОГОНЬ. Лечение — в ПАУЗА.";
        if (g.comp >= 0) return "Купе " + (g.comp + 1) + ". Выход — справа. Слева — под полку. Рюкзак — ПАУЗА.";
        Game.Wagon w = g.cur();
        if (w != null && w.locked && !w.unlocked) {
            return g.keys > 0
                ? "Переход закрыт — есть ключ! Иди вправо и открой дверь."
                : "Переход закрыт. Найди ключ в одном из купе этого вагона.";
        }
        if (g.wagonsPassed == 0) return "Держи правую сторону — идти к локомотиву. У двери жми ВОЙТИ.";
        return "Вагон " + g.wagon + " из " + Game.WAGONS + ". Вперёд — вправо. Рюкзак и настройки — ПАУЗА.";
    }

    static void smoothBar(List<DrawCmd> o, float x, float y, float w, float dispFrac, float ghostFrac, int c, String label) {
        rr(o, x, y, w, 26, 6, 0xF2151B26);
        float gw = w * Math.max(0f, Math.min(1f, ghostFrac));
        if (gw > 4) rr(o, x, y, gw, 26, 6, 0xAAFFE2D8);
        float fw = w * Math.max(0f, Math.min(1f, dispFrac));
        if (fw > 4) rr(o, x, y, fw, 26, 6, c);
        rrs(o, x, y, w, 26, 6, 0xBBC8A05A, 1);
        tsc(o, label, x + w / 2f, y + 19, 17, 0xFFFFFFFF);
    }

    static void hud(Game g, List<DrawCmd> o) {
        r(o, 0, 0, W, 76, 0xF4080C12);
        o.add(DrawCmd.line(0, 76, W, 76, AMBER, 2));

        // Строка 1 (y=12..34): локация + погода + компактный рюкзак.
        String wTag = Content.WEATHER_NAMES[Math.max(0, Math.min(3, g.weather))];
        String loc = (g.smoking ? "КУРИЛКА " + g.smokeLeftWagon + "-" + g.smokeRightWagon
            : "ВАГОН " + g.wagon + "/" + Game.WAGONS + (g.comp >= 0 ? " · К" + (g.comp + 1) : " · КОРИД."))
            + " · " + wTag;
        tb(o, loc, 18, 29, 20, TEXT);

        String inv = "Еда:" + g.food + "  Леч:" + g.med + "  Бат:" + g.batteries + "  Кл:" + g.keys
            + (g.tool.isEmpty() ? "" : "  · " + g.toolName(g.tool))
            + (g.weapon.isEmpty() ? "" : "  · " + g.weapon + "x" + g.weaponDur);
        tsc(o, inv, 598, 29, 17, DIM);

        // Крупный индикатор состояния Контролёра (смещён левее кнопки ПАУЗА x=1076).
        String mBadge;
        int mCol;
        if (g.smoking) { mBadge = "БЕЗОПАСНО"; mCol = TEAL; }
        else if (g.mState == Game.M_WARNING) { mBadge = "! ОН БЛИЗКО"; mCol = ICE; }
        else if (g.mState >= Game.M_ENTER && g.mState != Game.M_LEAVE) { mBadge = "! В ВАГОНЕ"; mCol = RED; }
        else if (g.mState == Game.M_LEAVE) { mBadge = "УХОДИТ..."; mCol = GOLD; }
        else if (g.quietMomentT > 0f) { mBadge = "ТИХО · ПОКОЙ"; mCol = GREEN; }
        else { mBadge = "ТИХО"; mCol = DIM; }
        rr(o, 864, 12, 198, 56, 9, g.mState == Game.M_WARNING ? 0xF0122A44 : (g.mState >= Game.M_ENTER && g.mState != Game.M_LEAVE ? 0xF0441616 : 0xEE141B26));
        rrs(o, 864, 12, 198, 56, 9, mCol, 2);
        tsc(o, mBadge, 963, 47, 19, mCol);

        // Строка 2 (y=42..68): 4 плавные шкалы + крупный значок батареи.
        smoothBar(o, 18, 42, 188, g.dispHp / 100f, g.ghostHp / 100f, 0xFFD94A4A, "ЗД. " + (int) Math.ceil(Math.max(0, g.hp)));
        smoothBar(o, 216, 42, 188, g.dispSanity / 100f, g.dispSanity / 100f, 0xFF8C6CC7, "РАСС. " + (int) Math.ceil(Math.max(0, g.sanity)));
        int bx = 414;
        rrs(o, bx, 43, 28, 24, 3, g.battery < 25f ? RED : GOLD, 2);
        r(o, bx + 28, 49, 4, 12, g.battery < 25f ? RED : GOLD);
        r(o, bx + 3, 46, 22 * Math.max(0f, Math.min(1f, g.dispBattery / 100f)), 18, g.battery < 25f ? RED : GOLD);
        smoothBar(o, bx + 38, 42, 182, g.dispBattery / 100f, g.dispBattery / 100f,
            g.battery < 25f ? 0xFFD85238 : 0xFFC9922A,
            (int) Math.ceil(Math.max(0, g.battery)) + "%  ·  x" + g.batteries);
        smoothBar(o, 646, 42, 206, g.dispStamina / 100f, g.dispStamina / 100f, 0xFF56A85C, "СИЛЫ " + (int) Math.ceil(Math.max(0, g.stamina)));

        // Единственная верхняя полоса-подсказка.
        String obj = objective(g);
        if (!obj.isEmpty() && g.state == Game.PLAY) {
            if (!obj.equals(g.lastObj)) { g.lastObj = obj; g.hintAnimT = 0.25f; }
            float hy = 82f - (g.hintAnimT > 0 ? (g.hintAnimT / 0.25f) * 8f : 0f);
            rr(o, 120, hy, 1040, 38, 9, g.mState == Game.M_WARNING ? 0xF40E2438 : 0xF40E131D);
            rrs(o, 120, hy, 1040, 38, 9, g.mState == Game.M_WARNING ? ICE : AMBER, 2);
            tsc(o, obj, 640, hy + 26, fitFont(obj, 1010, 19, 14), g.mState == Game.M_WARNING ? ICE : GOLD);
        }

        // Значки состояния тела (#15) слева под подсказкой (не кнопки!).
        if (g.state == Game.PLAY) {
            List<String> pills = new ArrayList<>();
            List<Integer> pCols = new ArrayList<>();
            if (g.bleeding) { pills.add("КРОВЬ"); pCols.add(RED); }
            if (g.limp) { pills.add("ХРОМОТА"); pCols.add(0xFFFF9A5C); }
            if (g.hurtHand) { pills.add("РУКА"); pCols.add(0xFFFF9A5C); }
            if (g.cold > 50f) { pills.add("ХОЛОД"); pCols.add(ICE); }
            if (g.hunger > 60f) { pills.add("ГОЛОД"); pCols.add(AMBER); }
            float pxPill = 16f;
            for (int pi = 0; pi < pills.size(); pi++) {
                String lbl = pills.get(pi);
                float pw = lbl.length() * 11.5f + 24f;
                int pc = pCols.get(pi);
                rr(o, pxPill, 126, pw, 30, 7, 0xEC16121A);
                rrs(o, pxPill, 126, pw, 30, 7, pc, 2);
                tsc(o, lbl, pxPill + pw * 0.5f, 147, 15, pc);
                pxPill += pw + 8f;
            }
        }

        // Баннер, тост или подсказка чувств/запаха (#16 — строго в одной полосе y=126..164).
        if (g.msgT > 0 && g.state == Game.PLAY) {
            int ma = (int) (242 * Math.min(1f, g.msgT / 0.5f));
            rr(o, 170, 126, 940, 38, 9, (ma << 24) | 0x131924);
            rrs(o, 170, 126, 940, 38, 9, (Math.min(255, ma) << 24) | (GOLD & 0xFFFFFF), 2);
            tsc(o, g.message, 640, 152, fitFont(g.message, 910, 19, 14), (Math.min(255, ma) << 24) | (TEXT & 0xFFFFFF));
        } else if (g.bannerT > 0 && g.state == Game.PLAY) {
            int ba = (int) (235 * Math.min(1f, g.bannerT / 0.6f));
            rr(o, 190, 126, 900, 36, 9, (ba << 24) | 0x241B12);
            rrs(o, 190, 126, 900, 36, 9, (Math.min(255, ba) << 24) | (AMBER & 0xFFFFFF), 1);
            tsc(o, g.banner, 640, 151, fitFont(g.banner, 870, 18, 14), (Math.min(255, ba + 20) << 24) | (GOLD & 0xFFFFFF));
        } else if (g.state == Game.PLAY) {
            String sc = g.senseCue();
            if (!sc.isEmpty()) {
                int sCol = g.senseColor();
                float sw = Math.max(240f, sc.length() * 12.5f + 44f);
                rr(o, W - sw - 16f, 126, sw, 32, 8, 0xE60E131D);
                rrs(o, W - sw - 16f, 126, sw, 32, 8, sCol, 1);
                tsc(o, sc, W - sw * 0.5f - 16f, 148, 16, sCol);
            }
        }
    }

    static void menu(Game g, List<DrawCmd> o) {
        img(o, "bg_menu", 0, 0, W, H, false, 255);
        r(o, 0, 0, W, H, 0x48050A12);
        snow(g, o, 55, 0, 0, W, H, 52f, 130);
        // Живой герой слева и дышащий Контролёр-маскот справа.
        float sway = (float) Math.sin(g.time * 1.4f) * 3f;
        glow(o, 220, 495, 135, 0xFFE9B0, 62);
        drawHeroRig(o, 220, 672, 338, false, g.time, 0f, false, 1f, 0f, 0f, (float) Math.sin(g.time * 2.1f) * 6f, 255, false);
        glow(o, 1060 + sway, 455, 165, 0xFFBE5A, 92);
        drawConductorRig(o, 1060, 672, 412, true, g.time, 0f, Game.M_COOLDOWN, 0f, 248, g.sc().accent);
        vignette(o, 112);
        float logoFade = g.screenAnimT > 0 ? Math.max(0.25f, 1f - g.screenAnimT / 0.28f) : 1f;
        img(o, "logo", 340, 18 - (1f - logoFade) * 14f, 600, 167, false, (int) (255 * logoFade));
        rr(o, 274, 198, 732, 48, 10, 0xE80A0E15);
        rrs(o, 274, 198, 732, 48, 10, 0xAAFFC95C, 2);
        tser(o, "Он уже пробил твой билет. Дойди до локомотива.", 640, 230, 24, TEXT, true);
    }

    static void help(Game g, List<DrawCmd> o) {
        img(o, "bg_menu", 0, 0, W, H, false, 255);
        r(o, 0, 0, W, H, 0xCC050A12);
        snow(g, o, 30, 0, 0, W, H, 40f, 80);
        drawHeroRig(o, 145, 668, 315, false, g.time, 0f, false, 1f, 0f, 0f, 3f, 255, false);
        vignette(o, 100);
        tser(o, "КАК ИГРАТЬ", 640, 86, 48, GOLD, true);
        rr(o, 272, 114, 956, 488, 14, 0xF00D121B);
        rrs(o, 272, 114, 956, 488, 14, 0xCCFFC95C, 2);
        String[] lines = {
            "Цель — дойти до локомотива (вагон 1).",
            "Держи палец справа — идти вперёд, слева — назад.",
            "В игре всегда только 3 кнопки: ПАУЗА, Свет/Уклон. и Главная.",
            "Кнопки никогда не двигают героя; можно держать шаг и жать.",
            "Фонарь нервно мигает? Это ОН — прячься и туши свет!",
            "Рюкзак, еда, лекарство, подручное и самопроверка — в ПАУЗА.",
            "В курилке между вагонами тепло, безопасно и сохранение."
        };
        float y = 178;
        for (String s : lines) { ts(o, "•  " + s, 308, y, 27, TEXT); y += 60; }
    }

    static void journal(Game g, List<DrawCmd> o) {
        img(o, "bg_menu", 0, 0, W, H, false, 255);
        r(o, 0, 0, W, H, 0xD8050A12);
        vignette(o, 100);
        tser(o, "ЖУРНАЛ ПРОВОДНИКА", 640, 74, 44, GOLD, true);
        tsc(o, "Твой билет из пяти обрывков одной жизни", 640, 110, 21, DIM);

        String[] shortNames = {"Ветеран", "Жена", "Дочь", "Машинист", "Свой труп"};
        for (int i = 0; i < 5; i++) {
            float bx = 40 + i * 244;
            boolean wDone = g.meta.scenarioWin[i];
            rr(o, bx, 132, 228, 58, 8, wDone ? 0xEE1A3824 : 0xEE141A24);
            rrs(o, bx, 132, 228, 58, 8, wDone ? GREEN : 0xAAC8A05A, 2);
            tsc(o, shortNames[i], bx + 114, 157, 20, TEXT);
            tsc(o, "память " + g.meta.truth[i] + "/5" + (wDone ? " · +" : ""), bx + 114, 180, 16, wDone ? GREEN : GOLD);
        }

        tsc(o, "Обрывков билета: " + g.meta.tickets + "    Забегов: " + g.meta.runs
            + "    Побед: " + g.meta.wins + "    Смертей: " + g.meta.deaths, 640, 222, 23, GOLD);
        if (g.meta.lastDeathWagon > 0)
            tsc(o, "Поезд помнит: рюкзак у старта (погиб у вагона " + g.meta.lastDeathWagon + ") · уроков: " + g.meta.learnedHints.size(), 640, 254, 18, TEAL);
        else if (!g.meta.learnedHints.isEmpty())
            tsc(o, "Уроков поезда в журнале: " + g.meta.learnedHints.size(), 640, 254, 18, TEAL);
        tsc(o, "Улучшения и навыки — за обрывки билета:", 640, 280, 18, DIM);
        if (g.msgT > 0) {
            rr(o, 320, 622, 920, 64, 10, 0xF210151F);
            rrs(o, 320, 622, 920, 64, 10, GOLD, 2);
            tsc(o, g.message, 780, 662, 21, GOLD);
        }
    }

    static void pauseModal(Game g, List<DrawCmd> o) {
        r(o, 0, 0, W, H, 0xC804060A);
        rr(o, 70, 56, 1140, 616, 18, 0xF60F151F);
        rrs(o, 70, 56, 1140, 616, 18, GOLD, 3);
        tser(o, "ПАУЗА · РЮКЗАК И НАСТРОЙКИ", 640, 108, 34, GOLD, true);
        String body = "ЗД " + (int) Math.ceil(g.hp) + " · РАСС " + (int) Math.ceil(g.sanity)
            + " · БАТ " + (int) Math.ceil(g.battery) + "% · ХОЛОД " + (int) g.cold + "% · ГОЛОД " + (int) g.hunger + "%"
            + (g.bleeding ? " · КРОВЬ!" : "") + (g.limp ? " · ХРОМОТА" : "") + (g.hurtHand ? " · РУКА" : "");
        tsc(o, body, 640, 138, fitFont(body, 1060, 18, 14), g.bleeding ? RED : TEAL);
        // Вертикальный разделитель колонок.
        o.add(DrawCmd.line(611, 156, 611, 592, 0x55C8A05A, 2));
        if (g.msgT > 0) {
            rr(o, 110, 612, 1060, 44, 9, 0xF2151C28);
            rrs(o, 110, 612, 1060, 44, 9, GOLD, 2);
            tsc(o, g.message, 640, 641, fitFont(g.message, 1020, 19, 14), GOLD);
        }
    }

    static void noteScroll(Game g, List<DrawCmd> o) {
        r(o, 0, 0, W, H, 0xC404060A);
        float p = Math.max(0f, Math.min(1f, g.noteAnim));
        float ease = 1f - (1f - p) * (1f - p) * (1f - p);
        float sw = 740f, sh = 52f + 448f * ease;
        float sx0 = 640f - sw / 2f;
        float sy0 = 338f - sh / 2f;
        img(o, "paper_scroll", sx0, sy0, sw, sh, false, 255);
        if (ease > 0.38f) {
            float ta = Math.min(1f, (ease - 0.38f) / 0.50f);
            int a = (int) (255 * ta);
            o.add(DrawCmd.textSerif(safeText(g.noteTitle), 640, sy0 + 102, 32, (a << 24) | (INK & 0xFFFFFF), true, true));
            o.add(DrawCmd.line(sx0 + 90, sy0 + 118, sx0 + sw - 90, sy0 + 118, (a << 24) | 0x7A5430, 2));
            wrapInk(o, g.noteBody, sx0 + 78, sy0 + 158, 22, (a << 24) | (INK_BODY & 0xFFFFFF), 42, 30);
        }
    }

    static void intro(Game g, List<DrawCmd> o) {
        img(o, "bg_compartment", 0, 0, W, H, false, 255);
        r(o, 0, 0, W, H, 0xA4050A12);
        glow(o, 185, 480, 130, 0xFFE9B0, 58);
        drawHeroRig(o, 185, 664, 330, false, g.time, 0f, false, 1f, 0f, 0f, 4f, 255, false);
        vignette(o, 100);
        rr(o, 340, 72, 860, 470, 14, 0xF00C1018);
        rrs(o, 340, 72, 860, 470, 14, g.sc().accent, 2);
        tser(o, g.sc().title, 770, 130, 44, g.sc().accent, true);
        tsc(o, g.sc().hero, 770, 170, 23, DIM);
        wrap(o, g.sc().intro, 384, 224, 23, TEXT, 54, 34);
        tsc(o, "Старт: вагон " + g.startWagon + " из " + Game.WAGONS + ". Цель — локомотив, вагон 1.", 770, 474, 23, GOLD);
        String ks = (g.meta.chosenKeepsake >= 0 && !Game.KEEPSAKE_NAMES[g.meta.chosenKeepsake].equals(g.sc().startItem))
            ? " + " + Game.KEEPSAKE_NAMES[g.meta.chosenKeepsake] : "";
        tsc(o, "С собой: " + g.sc().startItem + ks, 770, 512, 21, DIM);
    }

    static void event(Game g, List<DrawCmd> o) {
        if (g.endingChoice || g.trueEnding) {
            img(o, "bg_locomotive", 0, 0, W, H, false, 255);
            r(o, 0, 0, W, H, 0x5504060A);
            snow(g, o, 35, 640, 60, 620, 320, 78f, 110);
        } else {
            r(o, 0, 0, W, H, 0xDD04060A);
        }
        float slide = g.eventT > 0 ? (g.eventT / 0.32f) * 52f : 0f;
        rr(o, 290 + slide, 92, 940, 344, 14, PANEL);
        rrs(o, 290 + slide, 92, 940, 344, 14, g.sc().accent, 3);
        tser(o, g.currentEvent.title, 760 + slide, 160, 42, g.sc().accent, true);
        wrap(o, g.currentEvent.text, 340 + slide, 224, 26, TEXT, 48, 38);
        glow(o, 150, 480, 125, 0xFFE9B0, 62);
        drawHeroRig(o, 150, 668, 336, false, g.time, 0f, false, 1f, 0f, 0f, 3f, 255, false);
    }

    static void end(Game g, List<DrawCmd> o) {
        img(o, g.won ? "bg_locomotive" : "bg_menu", 0, 0, W, H, false, 255);
        r(o, 0, 0, W, H, 0xB4050A12);
        if (g.won) {
            glow(o, 185, 480, 130, 0xFFE9B0, 72);
            drawHeroRig(o, 185, 668, 345, false, g.time, 0f, false, 1f, 0f, 0f, 4f, 255, false);
        } else {
            drawHeroRig(o, 168, 668, 252, false, g.time, 0f, false, 0.78f, -14f, -12f, 0f, 240, true);
            glow(o, 1088, 445, 160, 0xFFBE5A, 92);
            drawConductorRig(o, 1088, 668, 412, true, g.time, 0f, Game.M_COOLDOWN, 0f, 248, g.sc().accent);
        }
        vignette(o, 110);
        float px0 = g.won ? 320f : 292f;
        float pw = g.won ? 860f : 636f;
        rr(o, px0, 70, pw, 474, 14, 0xF20C1018);
        rrs(o, px0, 70, pw, 474, 14, g.won ? GOLD : RED, 3);
        tser(o, g.endTitle, px0 + pw / 2f, 136, g.won ? 48 : 38, g.won ? GOLD : RED, true);
        wrap(o, g.endText, px0 + 36, 192, g.won ? 26 : 22, TEXT, g.won ? 44 : 35, g.won ? 35 : 30);
        if (!g.won && g.lastDeathLesson != null && !g.lastDeathLesson.isEmpty()) {
            rr(o, px0 + 24, 326, pw - 48, 118, 10, 0xF01C1810);
            rrs(o, px0 + 24, 326, pw - 48, 118, 10, GOLD, 2);
            tsc(o, "УРОК ПОЕЗДА (записан в Журнал):", px0 + pw / 2f, 353, 17, GOLD);
            wrap(o, g.lastDeathLesson, px0 + 40, 382, 18, TEXT, 46, 23);
        }
        tsc(o, "Вагонов пройдено: " + g.wagonsPassed + "   ·   Память: " + g.memories + "/5   ·   Обрывков: +" + g.ticketsEarned,
            px0 + pw / 2f, 474, 21, GOLD);
        tsc(o, g.won ? "Поезд остановлен. Журнал сохранил твою историю." : "Попробуй ещё раз — рюкзак и журнал ждут тебя.",
            px0 + pw / 2f, 514, 19, DIM);
    }
}
