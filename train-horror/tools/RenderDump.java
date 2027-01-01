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
        System.out.println("dumped " + name + " (" + cmds.size() + " cmds)");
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
                case 0: g.time = 1.2f; break;
                case 1: g.moving = true; g.walkT = 0.08f; break;
                case 2: g.moving = true; g.walkT = 0.30f; break;
                case 3: g.moving = true; g.walkT = 0.56f; break;
                case 4: g.moving = true; g.walkT = 0.82f; break;
                case 5: g.attackT = 0.34f; g.attackOffsetX = 32f; break;
                case 6: g.attackT = 0.21f; g.attackOffsetX = 46f; break;
                case 7: g.attackT = 0.08f; g.attackOffsetX = 18f; break;
                case 8: g.blockT = 0.50f; g.setAnim("block", 0.72f); g.animT = 0.36f; break;
                case 9: g.dodgeT = 0.30f; g.dodgeDir = 1; g.dodgeGhostX = 405; g.setAnim("dodge", 0.48f); g.animT = 0.24f; break;
                case 10: g.setAnim("pickup", 0.55f); g.animT = 0.28f; break;
                case 11: g.setAnim("eat", 0.70f); g.animT = 0.35f; break;
                case 12: g.setAnim("battery", 0.65f); g.animT = 0.32f; break;
                case 13: g.hurtT = 0.35f; g.setAnim("hurt", 0.45f); g.animT = 0.22f; break;
                case 14: g.comp = 1; g.hidden = true; g.breathT = 1.8f; break;
                case 15: g.setAnim("death", 1.2f); g.animT = 0.25f; break;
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
        g.cur().shortcut = true;
        g.px = Game.DOOR_X[1]; g.displayPx = g.px; g.facing = 1;
        g.cur().chalk[0] = true;
        dump(g, out, "05-corridor");

        // 05b corridor door opening scene
        g = freshPlay(7, 2);
        g.cur().enemies.clear();
        g.px = Game.DOOR_X[1]; g.displayPx = g.px; g.facing = 1;
        g.doorAnimKind = 0; g.doorAnimTarget = 1; g.doorAnimDur = 0.42f; g.doorAnimT = 0.14f;
        g.doorOpenIdx = 1; g.doorOpenT = 0.40f;
        dump(g, out, "05b-corridor-door-open");

        // 05c corridor monster warning flicker
        g = freshPlay(7, 2);
        g.cur().enemies.clear();
        g.px = 460; g.displayPx = 460; g.facing = 1;
        g.mState = Game.M_WARNING; g.mWarnDur = 9.0f; g.mStateT = 2.6f; g.time = 1.07f;
        g.msg("Фонарь нервно мигает... Это не батарейка — ОН близко!");
        dump(g, out, "05c-corridor-monster-warn");

        // 06 combat (step-in strike, enemy windup, NO floating button above enemy!)
        g = freshPlay(7, 0);
        g.cur().enemies.clear();
        g.px = 380; g.displayPx = 380; g.facing = 1;
        g.gun = true; g.ammo = 3; g.weapon = "Труба"; g.weaponDur = 4;
        Game.Enemy foe = new Game.Enemy(-1, 560, 42, 30, 10);
        foe.maxHp = 60; foe.flashT = 0.25f; foe.animState = Game.E_WINDUP; foe.windup = 0.50f; foe.stateT = 0.25f; foe.facing = -1;
        g.cur().enemies.add(foe);
        g.mWagon = g.wagon; g.mLoc = -1; g.mX = 830; g.mState = Game.M_STALK; g.mFacing = -1;
        g.attackT = 0.21f; g.attackOffsetX = 46f;
        g.burst(560, 500, 0xFFB03030, 14);
        g.floatText(600, 250, "-18", 0xFFFFD94D);
        g.msg("Попадание! Оно отлетает назад.");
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

        // 16 pause modal
        g = freshPlay(7, 0);
        g.px = 450; g.displayPx = 450;
        g.togglePause(); g.screenAnimT = 0;
        dump(g, out, "16-pause");

        // 17 note scroll fully unrolled
        g = freshPlay(7, 2);
        g.comp = 1; g.cur().decor[1] = 3; g.cur().enemies.clear();
        g.openNote("Записка · Купе 2",
            "Расписание врёт. Вагон седьмой не значится ни в одной книге.\n\nКогда фонарь начинает нервно мигать — это НЕ батарейка.\nВыключи свет, залезь под полку и не дыши.\n\nКлюч от перехода всегда лежит в этом же вагоне.");
        g.noteAnim = 1.0f; g.screenAnimT = 0;
        dump(g, out, "17-note-scroll");

        // Animation contact sheet frames
        dumpAnimHero(anim);
        dumpAnimMonsters(anim);
        dumpAnimConductor(anim);
    }
}
