import com.danil.trainhorror.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

// Дампит Render.frame(g) для всех 23 экранов игры + 3 наборов кадров анимации (герой, 5 монстров, Контролёр)
// в JSON для tools/render_preview.py и tools/make_anim_sheets.py (Android OpenJDK без libfontmanager.so).
public class RenderDump {
    static String esc(String s) {
        if (s == null) return "";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '\\': sb.append("\\\\"); break;
                case '"': sb.append("\\\""); break;
                case '\n': sb.append("\\n"); break;
                case '\r': sb.append("\\r"); break;
                case '\t': sb.append("\\t"); break;
                default:
                    if (c < 32) sb.append(String.format("\\u%04x", (int) c));
                    else sb.append(c);
            }
        }
        return sb.toString();
    }

    static void dump(Game g, File outDir, String name) throws Exception {
        List<DrawCmd> cmds = Render.frame(g);
        List<Render.Btn> btns = Render.buttons(g);
        int visBtns = 0;
        for (Render.Btn b : btns) if (b.draw) visBtns++;
        if (g.state == Game.PLAY && visBtns > 3) {
            throw new IllegalStateException("PLAY screen " + name + " has " + visBtns + " buttons (>3)!");
        }
        StringBuilder sb = new StringBuilder(cmds.size() * 112);
        sb.append("{\"w\":").append(Render.W).append(",\"h\":").append(Render.H).append(",\"cmds\":[");
        for (int i = 0; i < cmds.size(); i++) {
            DrawCmd d = cmds.get(i);
            if (i > 0) sb.append(',');
            sb.append("{\"t\":").append(d.type)
              .append(",\"x\":").append(d.x)
              .append(",\"y\":").append(d.y)
              .append(",\"w\":").append(d.w)
              .append(",\"h\":").append(d.h)
              .append(",\"r\":").append(d.radius)
              .append(",\"c\":").append(d.color)
              .append(",\"s\":").append(d.size)
              .append(",\"b\":").append(d.bold ? 1 : 0)
              .append(",\"ct\":").append(d.center ? 1 : 0)
              .append(",\"sf\":").append(d.serif ? 1 : 0);
            if (Math.abs(d.rot) > 0.01f) {
                sb.append(",\"rot\":").append(d.rot)
                  .append(",\"px\":").append(d.pivotX)
                  .append(",\"py\":").append(d.pivotY);
            }
            if (d.text != null) sb.append(",\"txt\":\"").append(esc(d.text)).append("\"");
            if (d.pts != null) {
                sb.append(",\"pts\":[");
                for (int k = 0; k < d.pts.length; k++) {
                    if (k > 0) sb.append(',');
                    sb.append(d.pts[k]);
                }
                sb.append(']');
            }
            sb.append('}');
        }
        sb.append("]}");
        File f = new File(outDir, name + ".json");
        try (OutputStreamWriter w = new OutputStreamWriter(new FileOutputStream(f), StandardCharsets.UTF_8)) {
            w.write(sb.toString());
        }
        System.out.println("dumped " + name + " (" + cmds.size() + " cmds, btns=" + visBtns + ")");
    }

    static Game freshPlay(int seed, int scenario) {
        Game.Meta meta = new Game.Meta();
        meta.tickets = 23; meta.runs = 4; meta.wins = 1; meta.deaths = 3;
        meta.truth[0] = 3; meta.truth[1] = 2; meta.keepsake[1] = true; meta.chosenKeepsake = 1;
        meta.verbs[0] = true; meta.verbs[1] = true; meta.verbs[3] = true; meta.verbs[4] = true;
        meta.lastDeathWagon = 14; meta.muted = false; meta.vibrate = true;
        Game g = new Game(meta, seed);
        g.instantTransitions = false;
        g.startRun();
        g.scenario = scenario;
        g.enterWagon(g.wagon);
        g.state = Game.PLAY; g.currentEvent = null;
        g.bannerT = 0; g.msgT = 0; g.transitionT = 0; g.screenAnimT = 0;
        return g;
    }

    static void dumpAnimHero(File animDir) throws Exception {
        String[] labels = {
            "01_idle", "02_walk1", "03_walk2", "04_walk3",
            "05_walk4", "06_step_in", "07_strike", "08_return",
            "09_block", "10_dodge", "11_pickup", "12_eat",
            "13_battery", "14_hurt", "15_hide", "16_death"
        };
        for (int i = 0; i < labels.length; i++) {
            Game g = freshPlay(7, 0);
            g.cur().enemies.clear(); g.cur().loot.clear();
            g.px = 500; g.displayPx = 500; g.facing = 1;
            switch (i) {
                case 0: g.time = 1.2f; g.moveBlend = 0f; break;
                case 1: g.moving = true; g.moveBlend = 1f; g.walkT = 0.08f; break;
                case 2: g.moving = true; g.moveBlend = 1f; g.walkT = 0.30f; break;
                case 3: g.moving = true; g.moveBlend = 1f; g.walkT = 0.56f; break;
                case 4: g.moving = true; g.moveBlend = 1f; g.walkT = 0.82f; break;
                case 5: g.attackT = 0.34f; g.attackOffsetX = 32f; g.moveBlend = 0.6f; break;
                case 6: g.attackT = 0.21f; g.attackOffsetX = 46f; g.moveBlend = 0.8f; break;
                case 7: g.attackT = 0.08f; g.attackOffsetX = 18f; g.moveBlend = 0.3f; break;
                case 8: g.blockT = 0.50f; g.setAnim("block", 0.72f); g.animT = 0.36f; g.moveBlend = 0f; break;
                case 9: g.dodgeT = 0.30f; g.dodgeDir = 1; g.dodgeGhostX = 405; g.setAnim("dodge", 0.48f); g.animT = 0.24f; g.moveBlend = 0.8f; break;
                case 10: g.pickupBlend = 0.24f; g.pickupKind = "med"; g.moveBlend = 0f; break;
                case 11: g.setAnim("eat", 0.70f); g.animT = 0.35f; g.moveBlend = 0f; break;
                case 12: g.setAnim("battery", 0.65f); g.animT = 0.32f; g.moveBlend = 0f; break;
                case 13: g.hurtT = 0.35f; g.setAnim("hurt", 0.45f); g.animT = 0.22f; g.moveBlend = 0f; break;
                case 14: g.comp = 1; g.hidden = true; g.hideBlend = 1f; g.breathT = 1.8f; break;
                case 15: g.setAnim("death", 1.2f); g.animT = 0.25f; g.moveBlend = 0f; break;
            }
            dump(g, animDir, "hero_" + labels[i]);
        }
    }

    static void dumpAnimMonsters(File animDir) throws Exception {
        String[] scNames = {"s0_soldier", "s1_wife", "s2_daughter", "s3_passenger", "s4_double"};
        String[] stNames = {"walkA", "walkB", "windup", "strike", "death"};
        for (int s = 0; s < 5; s++) {
            for (int k = 0; k < 5; k++) {
                Game g = freshPlay(11 + s, s);
                g.cur().enemies.clear(); g.cur().loot.clear();
                g.px = 290; g.displayPx = 290; g.facing = 1;
                Game.Enemy e = new Game.Enemy(-1, 560, 60, 30, 10);
                e.facing = -1;
                switch (k) {
                    case 0: e.animState = Game.E_WALK; e.walkPhase = 0.18f; g.time = 1.0f; break;
                    case 1: e.animState = Game.E_WALK; e.walkPhase = 0.68f; g.time = 1.4f; break;
                    case 2: e.animState = Game.E_WINDUP; e.windup = 0.55f; e.stateT = 0.20f; g.time = 1.8f; break;
                    case 3: e.animState = Game.E_STRIKE; e.stateT = 0.14f; g.time = 2.0f; break;
                    case 4: e.dead = true; e.animState = Game.E_DEATH; e.deathT = 0.34f; g.time = 2.3f; break;
                }
                g.cur().enemies.add(e);
                dump(g, animDir, "mon_" + scNames[s] + "_" + k + "_" + stNames[k]);
            }
        }
    }

    static void dumpAnimConductor(File animDir) throws Exception {
        String[] cNames = {"0_walkA", "1_walkB", "2_enter", "3_search", "4_windup", "5_punch", "6_leave"};
        for (int i = 0; i < cNames.length; i++) {
            Game g = freshPlay(21, 0);
            g.cur().enemies.clear(); g.cur().loot.clear();
            g.px = 280; g.displayPx = 280; g.facing = 1;
            g.mWagon = g.wagon; g.mLoc = -1; g.mX = 560;
            switch (i) {
                case 0: g.mState = Game.M_STALK; g.mWalkPhase = 0.18f; g.mFacing = -1; break;
                case 1: g.mState = Game.M_STALK; g.mWalkPhase = 0.68f; g.mFacing = -1; break;
                case 2: g.mState = Game.M_ENTER; g.mWalkPhase = 0.35f; g.mStateT = 0.4f; g.mFacing = -1; break;
                case 3: g.comp = 1; g.hidden = true; g.mLoc = 1; g.mX = 430; g.mState = Game.M_SEARCH; g.mStateT = 1.2f; g.mFacing = -1; break;
                case 4: g.mState = Game.M_WINDUP; g.mStateT = 0.35f; g.mFacing = -1; break;
                case 5: g.mState = Game.M_PUNCH; g.mStateT = 0.2f; g.mFacing = -1; break;
                case 6: g.mState = Game.M_LEAVE; g.mLeaving = true; g.mWalkPhase = 0.55f; g.mFacing = 1; break;
            }
            dump(g, animDir, "cond_" + cNames[i]);
        }
    }

    public static void main(String[] args) throws Exception {
        File out = new File(args.length > 0 ? args[0] : "build/render_json");
        out.mkdirs();
        File anim = new File("build/render_anim_json");
        anim.mkdirs();

        // 01 menu (with active run so «ПРОДОЛЖИТЬ» visible)
        Game g = freshPlay(7, 2);
        g.state = Game.MENU; g.screenAnimT = 0;
        dump(g, out, "01-menu");

        // 02 help
        g.state = Game.HELP; g.screenAnimT = 0;
        dump(g, out, "02-help");

        // 03 journal (Wagon 0 unlocked)
        Game.Meta mj = new Game.Meta();
        mj.tickets = 23; mj.runs = 8; mj.wins = 5; mj.deaths = 3;
        for (int i = 0; i < 5; i++) { mj.truth[i] = 3; mj.keepsake[i] = true; mj.scenarioWin[i] = true; }
        mj.chosenKeepsake = 1; mj.verbs[0] = true; mj.verbs[3] = true; mj.upgrades[0] = 3; mj.lastDeathWagon = 14;
        Game gj = new Game(mj, 7);
        gj.state = Game.JOURNAL; gj.screenAnimT = 0;
        dump(gj, out, "03-journal");

        // 04 intro
        g = freshPlay(7, 2);
        g.state = Game.INTRO; g.screenAnimT = 0;
        dump(g, out, "04-intro");

        // 05 corridor (near door 2)
        g = freshPlay(7, 2);
        g.cur().enemies.clear();
        g.cur().shortcut = true; g.cur().theme = 0; g.cur().fuseBroken = true; g.cur().compLocked[2] = true;
        g.px = Game.DOOR_X[1]; g.displayPx = g.px; g.facing = 1; g.snapCamera();
        g.cur().chalk[0] = true;
        dump(g, out, "05-corridor");

        // 05b corridor door opening scene
        g = freshPlay(7, 2);
        g.cur().enemies.clear(); g.cur().theme = 0;
        g.px = Game.DOOR_X[1]; g.displayPx = g.px; g.facing = 1; g.snapCamera();
        g.doorAnimKind = 0; g.doorAnimTarget = 1; g.doorAnimDur = 0.42f; g.doorAnimT = 0.14f;
        g.doorOpenIdx = 1; g.doorOpenT = 0.40f;
        dump(g, out, "05b-corridor-door-open");

        // 05c corridor monster warning flicker
        g = freshPlay(7, 2);
        g.cur().enemies.clear(); g.cur().theme = 1;
        g.px = 1045; g.displayPx = 1045; g.facing = 1; g.snapCamera();
        g.mState = Game.M_WARNING; g.mWarnDur = 9.0f; g.mStateT = 2.6f; g.time = 1.07f;
        g.msg("Фонарь нервно мигает... Это не батарейка — ОН близко!");
        dump(g, out, "05c-corridor-monster-warn");

        // 06 combat (real weapon in hand, step-in strike, enemy windup, counter cue!)
        g = freshPlay(7, 0);
        g.cur().enemies.clear(); g.cur().theme = 3;
        g.px = 920; g.displayPx = 920; g.facing = 1; g.snapCamera();
        g.gun = true; g.ammo = 3; g.weapon = "Топор"; g.weaponDur = 4;
        Game.Enemy foe = new Game.Enemy(-1, 1065, 42, 30, 10);
        foe.maxHp = 60; foe.flashT = 0.25f; foe.animState = Game.E_WINDUP; foe.windup = 0.50f; foe.stateT = 0.25f; foe.facing = -1;
        g.cur().enemies.add(foe);
        g.attackDur = 0.50f; g.attackT = 0.28f; g.attackOffsetX = 48f;
        g.burst(1065, 500, 0xFFFFD87A, 14);
        g.floatText(1105, 185, "КОНТР.! -38", 0xFFFFD87A);
        g.msg("Точный контрудар прямо в замах!");
        dump(g, out, "06-combat");

        // 07 compartments (all 5 unique backgrounds)
        int[] decors = {1, 3, 5, 8, 4};
        String[] dnames = {"07-comp-default", "07b-comp-kid", "07c-comp-wedding", "07d-comp-military", "07e-comp-burnt"};
        for (int i = 0; i < decors.length; i++) {
            g = freshPlay(7 + i, i % 5);
            g.comp = 1; g.cur().decor[1] = decors[i]; g.cur().compActionDone[1] = false;
            g.cur().enemies.clear(); g.cur().loot.clear();
            g.cur().loot.add(new Game.Loot(1, 430, i == 0 ? "key" : "med"));
            g.px = 540; g.displayPx = 540; g.facing = -1; g.hidden = false;
            g.mState = Game.M_COOLDOWN;
            dump(g, out, dnames[i]);
        }

        // 08 hide (Conductor enters compartment and searches bunk)
        g = freshPlay(7, 1);
        g.comp = 1; g.cur().decor[1] = 5; g.cur().enemies.clear();
        g.hidden = true; g.breathT = 1.6f;
        g.mWagon = g.wagon; g.mLoc = 1; g.mX = 440; g.mState = Game.M_SEARCH; g.mStateT = 1.3f; g.mFacing = -1;
        g.msg("Не дышишь. Фонарь качается рядом.");
        dump(g, out, "08-hide");

        // 09 dark
        g = freshPlay(7, 3);
        g.comp = 1; g.cur().decor[1] = 4; g.cur().enemies.clear();
        g.flashlight = false; g.battery = 0; g.batteries = 1; g.px = 520; g.displayPx = 520;
        g.msg("Фонарь погас! Нажми «БАТ.» слева внизу.");
        dump(g, out, "09-dark");

        // 10 event
        g = freshPlay(7, 2);
        g.comp = 1; g.cur().decor[1] = 3; g.triggerEvent(); g.eventT = 0; g.screenAnimT = 0;
        dump(g, out, "10-event");

        // 11 locomotive
        g = freshPlay(7, 3);
        g.wagon = 1; g.comp = -1; g.memories = 4; g.locomotive(); g.eventT = 0; g.screenAnimT = 0;
        dump(g, out, "11-locomotive");

        // 12 end win
        g.chooseEvent(0); g.screenAnimT = 0;
        dump(g, out, "12-end-win");

        // 13 end death
        Game gd = freshPlay(3, 4);
        gd.die("Контролёр догнал тебя и пробил билет."); gd.screenAnimT = 0;
        dump(gd, out, "13-end-death");

        // 14 smoking room
        g = freshPlay(7, 0);
        g.enterSmoking(g.wagon - 1);
        g.px = 500; g.displayPx = 500; g.transitionT = 0; g.screenAnimT = 0;
        dump(g, out, "14-smoking");

        // 15 wagon 0
        g = freshPlay(7, 4);
        g.wagonZero(); g.eventT = 0; g.screenAnimT = 0;
        dump(g, out, "15-wagon0");

        // 16 pause modal & new 1.0+12 screens (24..28)
        g = freshPlay(7, 0);
        g.px = 950; g.displayPx = 950; g.snapCamera();
        g.togglePause(); g.screenAnimT = 0;
        dump(g, out, "16-pause");

        g = freshPlay(7, 0); g.state = Game.SETTINGS; g.screenAnimT = 0;
        dump(g, out, "24-settings");

        g = freshPlay(7, 0); g.px = 950; g.displayPx = 950; g.snapCamera();
        g.food = 2; g.med = 1; g.batteries = 2; g.tool = "belt"; g.bleeding = true;
        g.state = Game.BACKPACK; g.screenAnimT = 0;
        dump(g, out, "25-backpack");

        g = freshPlay(7, 2); g.comp = 0; g.cur().decor[0] = 3; g.cur().npcIdx[0] = 0;
        g.openDialogue(0); g.screenAnimT = 0;
        dump(g, out, "26-dialogue-npc");

        // All 6 distinct carriage visual varieties (mid-corridor showing off-screen exit arrows + 8 doors!)
        String[] thNames = {"sleeper", "frozen", "flooded", "dining", "mail", "burnt"};
        for (int ti = 0; ti < 6; ti++) {
            Game gt = freshPlay(80 + ti, ti % 5);
            gt.cur().enemies.clear(); gt.cur().loot.clear();
            gt.cur().theme = ti; gt.cur().fuseBroken = (ti == 2 || ti == 4);
            gt.cur().compLocked[2] = true; gt.cur().compLocked[5] = (ti % 2 == 0);
            gt.px = 1180f; gt.displayPx = 1180f; gt.facing = 1; gt.snapCamera();
            dump(gt, out, "theme_" + ti + "_" + thNames[ti]);
        }

        // Exact-clipped mirror reflection on burnt compartment window (#36)
        Game gmr = freshPlay(90, 1);
        gmr.comp = 1; gmr.cur().decor[1] = 4; gmr.cur().anomaly = 2; gmr.weather = Game.W_STATION;
        gmr.cur().enemies.clear(); gmr.cur().loot.clear(); gmr.px = 380; gmr.displayPx = 380;
        dump(gmr, out, "27-window-mirror-burnt");

        // Finite breath reserve low pulse under bunk (#34, #35)
        Game gbh = freshPlay(91, 0);
        gbh.comp = 1; gbh.cur().decor[1] = 1; gbh.cur().enemies.clear();
        gbh.hidden = true; gbh.hideBlend = 1f; gbh.holdingBreath = true; gbh.breathReserve = 22f;
        dump(gbh, out, "28-hide-breath-low");

        // Hero real weapon attack contact sheet (Pipe, Axe, Knife, Fist — 4 phases each!)
        String[] wpns = {"Труба", "Топор", "Нож", ""};
        String[] wtags = {"pipe", "axe", "knife", "fist"};
        float[] atkPs = {0.0f, 0.20f, 0.44f, 0.64f};
        for (int wi = 0; wi < wpns.length; wi++) {
            for (int pi = 0; pi < atkPs.length; pi++) {
                Game ga = freshPlay(120 + wi, 0);
                ga.cur().enemies.clear(); ga.cur().loot.clear(); ga.cur().theme = 0;
                ga.px = 500; ga.displayPx = 500; ga.facing = 1; ga.snapCamera();
                ga.weapon = wpns[wi]; ga.weaponDur = 5;
                ga.attackDur = 0.42f;
                ga.attackT = atkPs[pi] <= 0f ? 0f : ga.attackDur * (1f - atkPs[pi]);
                ga.attackOffsetX = atkPs[pi] > 0.2f ? 42f : 0f;
                Game.Enemy e = new Game.Enemy(-1, 665, 60, 20, 8); e.facing = -1;
                e.animState = pi == 2 ? Game.E_STAGGER : (pi == 1 ? Game.E_WINDUP : Game.E_IDLE);
                e.stateT = 0.30f; e.windup = 0.4f;
                ga.cur().enemies.add(e);
                dump(ga, anim, "atk_" + wtags[wi] + "_" + pi);
            }
        }

        // 17 note scroll fully unrolled
        g = freshPlay(7, 2);
        g.comp = 1; g.cur().decor[1] = 3; g.cur().enemies.clear();
        g.openNote("Записка · Купе 2",
            "Расписание врёт. Вагон седьмой не значится ни в одной книге.\n\nКогда фонарь начинает нервно мигать — это НЕ батарейка.\nВыключи свет, залезь под полку и не дыши.\n\nКлюч от перехода всегда лежит в этом же вагоне.");
        g.noteAnim = 1.0f; g.screenAnimT = 0;
        dump(g, out, "17-note-scroll");

        // Animation contact sheet: Dedicated Resting Idle Sheet (Hero, Controller, 5 Monsters)
        String[] idLabels = {"h0_neutral", "h1_breathe", "h2_glance", "h3_cold",
            "c0_neutral", "c1_breathe", "m0_soldier", "m1_wife", "m2_daughter", "m3_passenger", "m4_double"};
        for (int i = 0; i < idLabels.length; i++) {
            Game gi = freshPlay(31 + i, i >= 6 ? i - 6 : 0);
            gi.cur().enemies.clear(); gi.cur().loot.clear();
            gi.px = 500; gi.displayPx = 500; gi.facing = 1; gi.moveBlend = 0f;
            if (i == 0) { gi.time = 0.0f; }
            else if (i == 1) { gi.time = 0.75f; }
            else if (i == 2) { gi.time = 1.2f; gi.glanceT = 0.5f; gi.glanceDir = -1; }
            else if (i == 3) { gi.time = 1.55f; gi.cold = 85f; }
            else if (i == 4 || i == 5) {
                gi.px = 180; gi.displayPx = 180;
                gi.mWagon = gi.wagon; gi.mLoc = -1; gi.mX = 560; gi.mFacing = -1;
                gi.mState = Game.M_STALK; gi.mMoveBlend = 0f; gi.time = (i == 4 ? 0.0f : 0.8f);
            } else {
                gi.px = 180; gi.displayPx = 180;
                Game.Enemy e = new Game.Enemy(-1, 560, 60, 30, 10);
                e.facing = -1; e.animState = Game.E_IDLE; e.moveBlend = 0f; gi.time = 1.0f;
                gi.cur().enemies.add(e);
            }
            dump(gi, anim, "idle_" + idLabels[i]);
        }

        // Animation contact sheet: Physical Transitions (Hide climb, Door 4-phase, Pickup, Combat)
        // Row 1: Hide (6 frames)
        float[] hbVals = {0.0f, 0.25f, 0.55f, 0.85f, 1.0f, 0.45f};
        for (int i = 0; i < hbVals.length; i++) {
            Game gh = freshPlay(41, 0);
            gh.comp = 1; gh.cur().decor[1] = 1; gh.cur().enemies.clear(); gh.cur().loot.clear();
            gh.hideStartX = 280f; gh.px = 280f; gh.displayPx = 280f; gh.facing = -1;
            gh.hideBlend = hbVals[i]; gh.hideDir = (i == 5 ? -1 : (i == 4 ? 0 : 1));
            gh.hidden = (i == 4); if (i == 4) gh.breathT = 1.8f;
            dump(gh, anim, "tr_hide_" + i);
        }
        // Row 2: Door 4-phase (4 frames)
        float[] dLeft = {0.50f, 0.34f, 0.14f, 0.03f};
        for (int i = 0; i < dLeft.length; i++) {
            Game gdr = freshPlay(42, 0);
            gdr.cur().enemies.clear(); gdr.cur().loot.clear();
            gdr.px = Game.DOOR_X[1]; gdr.displayPx = gdr.px; gdr.facing = 1;
            gdr.doorAnimKind = 0; gdr.doorAnimTarget = 1; gdr.doorAnimDur = 0.60f; gdr.doorAnimT = dLeft[i];
            gdr.doorOpenIdx = 1; gdr.doorOpenT = 0.4f;
            dump(gdr, anim, "tr_door_" + i);
        }
        // Row 3: Pickup (4 frames)
        float[] pkLeft = {0.42f, 0.26f, 0.14f, 0.04f};
        for (int i = 0; i < pkLeft.length; i++) {
            Game gpk = freshPlay(43, 0);
            gpk.comp = 1; gpk.cur().decor[1] = 1; gpk.cur().enemies.clear(); gpk.cur().loot.clear();
            gpk.px = 500; gpk.displayPx = 500; gpk.facing = 1; gpk.pickupBlend = pkLeft[i]; gpk.pickupKind = "med";
            dump(gpk, anim, "tr_pick_" + i);
        }
        // Row 4: Combat (4 frames)
        for (int i = 0; i < 4; i++) {
            Game gcb = freshPlay(44, 0);
            gcb.cur().enemies.clear(); gcb.cur().loot.clear();
            gcb.px = 420; gcb.displayPx = 420; gcb.facing = 1; gcb.moveBlend = (i == 0 ? 0f : 0.7f); gcb.weapon = "Топор"; gcb.weaponDur = 4; gcb.snapCamera();
            Game.Enemy e = new Game.Enemy(-1, 560, 50, 30, 10); e.facing = -1;
            if (i == 0) { e.animState = Game.E_IDLE; e.moveBlend = 0f; }
            else if (i == 1) { gcb.attackDur = 0.42f; gcb.attackT = 0.34f; gcb.attackOffsetX = 12f; e.animState = Game.E_WINDUP; e.windup = 0.45f; e.stateT = 0.25f; }
            else if (i == 2) { gcb.attackDur = 0.42f; gcb.attackT = 0.20f; gcb.attackOffsetX = 46f; e.animState = Game.E_STAGGER; e.staggerT = 0.35f; e.stateT = 0.35f; e.flashT = 0.25f; gcb.burst(560, 495, 0xFFB03030, 12); }
            else { gcb.attackDur = 0.42f; gcb.attackT = 0.06f; gcb.attackOffsetX = 10f; e.animState = Game.E_IDLE; e.moveBlend = 0f; }
            gcb.cur().enemies.add(e);
            dump(gcb, anim, "tr_cbt_" + i);
        }

        // New 1.0+11 showcase screens (18..23)
        g = freshPlay(51, 3);
        g.comp = 1; g.cur().decor[1] = 1; g.weather = Game.W_TUNNEL; g.flashlight = true; g.battery = 62;
        g.cold = 72; g.bleeding = true; g.tool = "bottle"; g.px = 455; g.displayPx = 455;
        dump(g, out, "18-weather-tunnel");

        g = freshPlay(52, 0);
        g.comp = 1; g.cur().decor[1] = 1; g.weather = Game.W_STATION; g.cur().teaDone[1] = false; g.px = 465; g.displayPx = 465;
        g.quietMomentT = 5.0f; g.msg("За окном проносится станция... Поезд не останавливается.");
        dump(g, out, "19-weather-station");

        g = freshPlay(53, 0);
        g.food = 2; g.med = 1; g.batteries = 2; g.tool = "belt"; g.bleeding = true; g.cold = 60; g.hunger = 45;
        g.meta.verbs[0] = true; g.meta.verbs[1] = true; g.togglePause(); g.screenAnimT = 0;
        dump(g, out, "20-pause-bag");

        g = freshPlay(54, 0);
        SelfAudit.Report rep = SelfAudit.run(g);
        g.openNote("Самопроверка · VAGON 0", rep.toRussianText());
        g.noteAnim = 1.0f; g.screenAnimT = 0;
        dump(g, out, "21-self-audit-scroll");

        g = freshPlay(55, 2);
        g.comp = 1; g.cur().decor[1] = 1; g.cur().enemies.clear(); g.cur().teaDone[1] = false;
        g.px = 455; g.displayPx = 455; g.quietMomentT = 6.0f;
        dump(g, out, "22-tea-quiet-moment");

        g = freshPlay(56, 1);
        g.comp = 1; g.cur().decor[1] = 5; g.cur().enemies.clear();
        g.mState = Game.M_WARNING; g.mWarnDur = 9.0f; g.mStateT = 2.0f; g.soundCueT = 2.0f; g.soundCueDir = 1;
        g.soundCueLabel = "ТЯЖЁЛЫЕ ШАГИ · ОН"; g.soundCueColor = 0xFFA8D8FF;
        g.px = 420; g.displayPx = 420;
        dump(g, out, "23-lantern-spill-warn");

        // Animation contact sheet frames
        dumpAnimHero(anim);
        dumpAnimMonsters(anim);
        dumpAnimConductor(anim);
    }
}
