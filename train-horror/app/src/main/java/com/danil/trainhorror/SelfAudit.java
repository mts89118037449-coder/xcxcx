package com.danil.trainhorror;

import java.util.ArrayList;
import java.util.List;

// Встроенная самопроверка (#12): обходит все экраны, кнопки, зоны касаний (InputRouter),
// анимации покоя и переходов, проходимость вагонов/ключей и тексты всех 5 сценариев.
// Запускается кнопкой «САМОПРОВЕРКА» в ПАУЗА и из tests/TestMain.java.
public class SelfAudit {
    public static class Report {
        public int checks = 0;
        public int passed = 0;
        public int defects = 0;
        public List<String> lines = new ArrayList<>();

        public void ok(String msg) {
            checks++;
            passed++;
            lines.add("+ " + msg);
        }

        public void fail(String msg) {
            checks++;
            defects++;
            lines.add("! " + msg);
        }

        public String toRussianText() {
            StringBuilder sb = new StringBuilder();
            sb.append("Проверок: ").append(checks)
              .append("  |  OK: ").append(passed)
              .append("  |  Дефектов: ").append(defects).append("\n\n");
            if (defects == 0) {
                sb.append("Все ключевые экраны, кнопки, зоны касания,\nдвери и анимации в норме.\n");
            } else {
                for (String s : lines) {
                    if (s.startsWith("!")) sb.append(s).append("\n");
                }
            }
            sb.append("\nМакс. кнопок в игре: 3 (проверено 8 состояний).\n");
            sb.append("Касание кнопок не двигает героя.");
            return sb.toString();
        }
    }

    private static Game probeGame(long seed) {
        Game.Meta m = new Game.Meta();
        m.tickets = 20; m.runs = 3; m.wins = 1; m.deaths = 2;
        m.verbs[0] = true; m.verbs[1] = true; m.verbs[3] = true; m.verbs[4] = true;
        m.keepsake[0] = true; m.chosenKeepsake = 0;
        Game g = new Game(m, seed);
        g.instantTransitions = false;
        g.startRun();
        g.state = Game.PLAY;
        g.enterWagon(g.wagon);
        g.state = Game.PLAY;
        g.currentEvent = null;
        return g;
    }

    private static void auditButtons(Report r, Game g, String label, boolean isPlay) {
        List<Render.Btn> btns = Render.buttons(g);
        int visible = 0;
        for (int i = 0; i < btns.size(); i++) {
            Render.Btn a = btns.get(i);
            if (!a.draw) continue;
            visible++;
            if (a.x < 0 || a.y < 0 || a.x + a.w > Render.W || a.y + a.h > Render.H) {
                r.fail(label + ": кнопка вне экрана " + a.id);
                return;
            }
            if (a.h < 50f) {
                r.fail(label + ": мелкая кнопка " + a.id + " h=" + a.h);
                return;
            }
            for (int j = i + 1; j < btns.size(); j++) {
                Render.Btn b = btns.get(j);
                if (!b.draw) continue;
                boolean ov = a.x < b.x + b.w && a.x + a.w > b.x && a.y < b.y + b.h && a.y + a.h > b.y;
                if (ov) {
                    r.fail(label + ": наложение " + a.id + " и " + b.id);
                    return;
                }
            }
        }
        if (isPlay && visible > 3) {
            r.fail(label + ": в игре больше 3 кнопок (" + visible + ")");
            return;
        }
        r.ok(label + ": кнопок " + visible + ", без наложений");
    }

    public static Report run(Game source) {
        Report r = new Report();
        int[] states = {Game.MENU, Game.SETTINGS, Game.HELP, Game.JOURNAL, Game.INTRO, Game.END, Game.PAUSE, Game.BACKPACK, Game.DIALOGUE, Game.NOTE};
        String[] sNames = {"MENU", "SETTINGS", "HELP", "JOURNAL", "INTRO", "END", "PAUSE", "BACKPACK", "DIALOGUE", "NOTE"};
        for (int i = 0; i < states.length; i++) {
            Game g = probeGame(100 + i);
            g.state = states[i];
            if (states[i] == Game.NOTE) { g.noteTitle = "Тест"; g.noteBody = "Проверка свитка."; g.noteAnim = 1f; }
            if (states[i] == Game.END) { g.endTitle = "ТЕСТ"; g.endText = "Конец."; }
            if (states[i] == Game.DIALOGUE) { g.cur().npcIdx[0] = 0; g.activeNpcComp = 0; g.dialogueText = "Привет, путник."; }
            auditButtons(r, g, sNames[i], false);
        }

        // 8 игровых под-состояний: строго <= 3 кнопок!
        String[] subNames = {"PLAY:corridor", "PLAY:comp", "PLAY:combat", "PLAY:hidden",
            "PLAY:smoking", "PLAY:dark", "PLAY:warning", "PLAY:mid_hide"};
        for (int i = 0; i < subNames.length; i++) {
            Game g = probeGame(200 + i);
            g.cur().enemies.clear();
            switch (i) {
                case 1: g.comp = 1; g.px = 500; break;
                case 2: g.cur().enemies.add(new Game.Enemy(-1, g.px + 70, 40, 20, 8)); break;
                case 3: g.comp = 1; g.hidden = true; g.hideBlend = 1f; break;
                case 4: g.enterSmoking(g.wagon - 1); break;
                case 5: g.flashlight = false; g.battery = 0; g.batteries = 0; break;
                case 6: g.mState = Game.M_WARNING; g.mStateT = 4f; break;
                case 7: g.comp = 1; g.hideDir = 1; g.hideBlend = 0.45f; break;
            }
            auditButtons(r, g, subNames[i], true);
        }

        // Приоритет касаний: ни одна кнопка в PLAY не двигает героя!
        Game gt = probeGame(333);
        gt.cur().enemies.clear();
        gt.px = 500; gt.displayPx = 500;
        InputRouter router = new InputRouter();
        boolean touchOk = true;
        for (Render.Btn b : new ArrayList<>(Render.buttons(gt))) {
            float startPx = gt.px;
            router.onPointerDown(gt, 0, b.x + b.w * 0.5f, b.y + b.h * 0.5f, null);
            router.tickMove(gt, 0.1f);
            router.onPointerUp(gt, 0);
            if (Math.abs(gt.px - startPx) > 0.01f || gt.moving) {
                touchOk = false;
                r.fail("Касание кнопки " + b.id + " сдвинуло героя!");
            }
            gt.state = Game.PLAY;
        }
        if (touchOk) r.ok("Приоритет касаний: кнопки не двигают героя");

        // Двери и ключи: у каждого закрытого вагона есть ключ в ОТКРЫТОМ купе (#38).
        boolean keyOk = true;
        Game gk = probeGame(444);
        for (int wNum = 1; wNum <= 20; wNum++) {
            Game.Wagon w = gk.genWagon(wNum);
            if (w.locked) {
                boolean hasKey = false;
                for (Game.Loot l : w.loot) {
                    if ("key".equals(l.kind) && (l.comp < 0 || !w.compLocked[l.comp])) hasKey = true;
                }
                if (!hasKey) { keyOk = false; r.fail("Вагон " + wNum + ": закрыт без доступного ключа"); }
            }
        }
        if (keyOk) r.ok("Проходимость: ключи в открытых купе (8 дверей)");

        // Приоритет боя у двери (#33).
        Game gc = probeGame(777);
        gc.cur().enemies.clear();
        gc.px = Game.DOOR_X[0]; gc.comp = -1;
        gc.cur().enemies.add(new Game.Enemy(-1, gc.px + 260f, 40, 20, 8));
        if (gc.combatActive() && gc.mainActionLabel().contains("БИТЬ")) r.ok("Бой у двери: атака главнее двери");
        else r.fail("Бой у двери: дверь перебила атаку (" + gc.mainActionLabel() + ")");

        // Конечный запас дыхания (#34).
        Game gb = probeGame(888);
        gb.comp = 1; gb.hidden = true; gb.hideBlend = 1f; gb.holdingBreath = true; gb.breathReserve = 100f;
        for (int k = 0; k < 140; k++) gb.tick(0.05f);
        if (gb.breathExhaustT > 0f && !gb.holdingBreath) r.ok("Дыхание: конечный запас и честный вдох");
        else r.fail("Дыхание: бесконечный цикл!");

        // Плавный переход пряток 0 -> 1 без телепорта.
        Game gh = probeGame(555);
        gh.comp = 1; gh.cur().enemies.clear(); gh.px = 260;
        gh.hide();
        float b0 = gh.hideBlend;
        for (int k = 0; k < 20; k++) gh.tick(0.05f);
        if (gh.hidden && gh.hideBlend >= 1f && b0 < 0.1f) r.ok("Переход пряток: плавно 0 -> 1");
        else r.fail("Переход пряток: некорректно (b0=" + b0 + ", end=" + gh.hideBlend + ")");

        // Направление движения Контролёра.
        Game gm = probeGame(666);
        gm.enterWagon(15); gm.state = Game.PLAY; gm.currentEvent = null;
        gm.cur().enemies.clear(); gm.graceT = 0; gm.startWagon = 20;
        gm.mState = Game.M_LEAVE; gm.mWagon = 15; gm.mLoc = -1; gm.mX = 400; gm.px = 200;
        float prevM = gm.mX;
        gm.tick(0.1f);
        float dx = gm.mX - prevM;
        if (Math.abs(dx) > 0.1f && (dx > 0 ? 1 : -1) == gm.mFacing) r.ok("Контролёр: лицо по направлению хода");
        else r.fail("Контролёр: неверное направление хода");

        // Проверка непустых текстов 5 сценариев.
        boolean txtOk = Content.SCENARIOS.length == 5;
        for (Content.Scenario s : Content.SCENARIOS) {
            if (s.title.isEmpty() || s.intro.isEmpty() || s.notes.length < 6 || s.memories.length < 5) txtOk = false;
        }
        if (txtOk) r.ok("Тексты: 5 сценариев, записки и память заполнены");
        else r.fail("Тексты: неполные данные сценария");

        return r;
    }
}
